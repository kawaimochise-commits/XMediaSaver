package com.xmediasaver.app.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

object XUrlParser {
    private val LINK_REGEX = Regex(
        """^(?:(?:https?://)?(?:www\.|mobile\.)?(?:x|twitter)\.com/|@)?(\w{1,15})(?:/status/(\d+))?(?:[/?#].*)?$""",
        RegexOption.IGNORE_CASE
    )

    fun parse(rawInput: String): ParsedTarget? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null
        val match = LINK_REGEX.matchEntire(trimmed) ?: return null
        val username = match.groupValues[1]
        val tweetId = match.groupValues[2].ifBlank { null }
        return ParsedTarget(username = username, tweetId = tweetId)
    }

    /**
     * Extracts the first x.com/twitter.com URL from a shared text snippet (e.g., from Android Share sheet).
     */
    fun extractFromSharedText(shared: String): String {
        val urlRegex = Regex("""https?://(?:www\.|mobile\.)?(?:x|twitter)\.com/\S+""", RegexOption.IGNORE_CASE)
        return urlRegex.find(shared)?.value?.trimEnd('.', ',', ')') ?: shared.trim()
    }
}

object OwnPostFilter {
    /**
     * Mirrors the Python `own_post` check:
     * Keep only posts uploaded by the profile owner (not retweets, quotes, or replies to others).
     */
    fun isOwnPost(
        authorScreenName: String,
        ownerLower: String,
        isRetweet: Boolean,
        isQuote: Boolean,
        tweetId: String,
        conversationId: String,
        replyId: String,
        replyToScreenName: String,
        fullText: String
    ): Boolean {
        if (isRetweet || isQuote) return false
        if (authorScreenName.lowercase() != ownerLower) return false
        val replyToLower = replyToScreenName.lowercase()
        val isReply = replyId.isNotBlank() ||
            replyToLower.isNotBlank() ||
            (conversationId.isNotBlank() && conversationId != "0" && conversationId != tweetId)
        if (isReply && replyToLower != ownerLower) return false
        if (fullText.trimStart().startsWith("@") && replyToLower != ownerLower) return false
        return true
    }
}

class XApiClient(
    private val httpClient: OkHttpClient,
    private val settingsStore: SettingsStore
) {

    /**
     * Ensures we have a valid `ct0` CSRF token matching the user's `auth_token`.
     * X sets `ct0` automatically in Set-Cookie when hitting x.com with `auth_token`.
     */
    private fun resolveCt0(authToken: String, forceRefresh: Boolean = false): String {
        val override = settingsStore.ct0Override
        if (override.isNotBlank()) return override
        if (!forceRefresh && settingsStore.cachedCt0.isNotBlank()) {
            return settingsStore.cachedCt0
        }

        val request = Request.Builder()
            .url("https://x.com/home")
            .header("User-Agent", USER_AGENT)
            .header("Cookie", "auth_token=$authToken")
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .build()

        httpClient.newCall(request).execute().use { response ->
            val setCookies = response.headers("Set-Cookie")
            for (cookie in setCookies) {
                val match = CT0_COOKIE_REGEX.find(cookie)
                if (match != null) {
                    val ct0 = match.groupValues[1]
                    settingsStore.cachedCt0 = ct0
                    return ct0
                }
            }
        }
        throw IOException(
            "Could not obtain ct0 CSRF token from x.com. Verify your auth_token is valid (or set ct0 in Settings)."
        )
    }

    suspend fun verifyCookie(): Result<String> = withContext(Dispatchers.IO) {
        try {
            val authToken = settingsStore.authToken
            if (authToken.isBlank()) {
                return@withContext Result.failure(IOException("Save your auth_token cookie first."))
            }
            val ct0 = resolveCt0(authToken, forceRefresh = true)
            Result.success("Cookie verified (ct0 token ready: ${ct0.take(8)}…).")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun scanTarget(
        target: ParsedTarget,
        mode: ScanMode,
        ownPostsOnly: Boolean,
        maxPages: Int,
        onProgress: (note: String, skippedDelta: Int) -> Unit,
        onItemFound: (MediaItem) -> Unit
    ) = withContext(Dispatchers.IO) {
        val authToken = settingsStore.authToken
        if (authToken.isBlank()) {
            throw IOException("Save your login cookie (auth_token) in Settings first.")
        }

        onProgress("Authenticating session…", 0)
        var ct0 = resolveCt0(authToken, forceRefresh = false)
        val seenFiles = HashSet<String>()

        if (target.isPost && target.tweetId != null) {
            onProgress("Fetching post ${target.tweetId}…", 0)
            val json = executeGraphQlWithRefresh(
                authToken = authToken,
                initialCt0 = ct0,
                endpoint = TWEET_DETAIL_ENDPOINT,
                variables = JSONObject().apply {
                    put("focalTweetId", target.tweetId)
                    put("with_rux_injections", false)
                    put("includePromotedContent", false)
                    put("withCommunity", true)
                    put("withQuickPromoteEligibilityTweetFields", true)
                    put("withBirdwatchNotes", true)
                    put("withVoice", true)
                    put("withV2Timeline", true)
                },
                features = DEFAULT_FEATURES,
                fieldToggles = TWEET_DETAIL_FIELD_TOGGLES
            ).also { ct0 = settingsStore.cachedCt0.ifBlank { ct0 } }

            val extracted = extractTweetsFromJson(json)
            for (tweet in extracted) {
                currentCoroutineContext().ensureActive()
                if (tweet.tweetId == target.tweetId || extracted.size == 1) {
                    emitMediaFromTweet(
                        tweet = tweet,
                        mode = mode,
                        seenFiles = seenFiles,
                        onItemFound = onItemFound
                    )
                }
            }
            return@withContext
        }

        // Profile scan: resolve userId, then paginate UserMedia
        onProgress("Looking up @${target.username}…", 0)
        val userJson = executeGraphQlWithRefresh(
            authToken = authToken,
            initialCt0 = ct0,
            endpoint = USER_BY_SCREEN_NAME_ENDPOINT,
            variables = JSONObject().apply {
                put("screen_name", target.username)
                put("withSafetyModeUserFields", true)
            },
            features = USER_FEATURES,
            fieldToggles = USER_FIELD_TOGGLES
        ).also { ct0 = settingsStore.cachedCt0.ifBlank { ct0 } }

        val userResult = userJson
            .optJSONObject("data")
            ?.optJSONObject("user")
            ?.optJSONObject("result")
            ?: throw IOException("Profile @${target.username} was not found.")

        val userId = userResult.optString("rest_id")
        if (userId.isBlank()) {
            val reason = userResult.optString("reason")
            throw IOException(
                if (reason.isNotBlank()) "Account unavailable: $reason"
                else "Could not resolve profile ID for @${target.username}."
            )
        }

        val ownerLower = target.username.lowercase()
        var cursor: String? = null
        var page = 0
        var emptyPages = 0

        while (page < maxPages) {
            currentCoroutineContext().ensureActive()
            page++
            onProgress("Scanning page $page of @${target.username}…", 0)

            val variables = JSONObject().apply {
                put("userId", userId)
                put("count", 40)
                put("includePromotedContent", false)
                put("withClientEventToken", false)
                put("withBirdwatchNotes", false)
                put("withVoice", true)
                put("withV2Timeline", true)
                if (!cursor.isNullOrBlank()) {
                    put("cursor", cursor)
                }
            }

            val timelineJson = executeGraphQlWithRefresh(
                authToken = authToken,
                initialCt0 = ct0,
                endpoint = USER_MEDIA_ENDPOINT,
                variables = variables,
                features = DEFAULT_FEATURES,
                fieldToggles = JSONObject()
            )

            val tweets = extractTweetsFromJson(timelineJson)
            var addedThisPage = 0
            var skippedThisPage = 0

            for (tweet in tweets) {
                currentCoroutineContext().ensureActive()
                if (ownPostsOnly) {
                    val keep = OwnPostFilter.isOwnPost(
                        authorScreenName = tweet.authorScreenName,
                        ownerLower = ownerLower,
                        isRetweet = tweet.isRetweet,
                        isQuote = tweet.isQuote,
                        tweetId = tweet.tweetId,
                        conversationId = tweet.conversationId,
                        replyId = tweet.replyId,
                        replyToScreenName = tweet.replyToScreenName,
                        fullText = tweet.fullText
                    )
                    if (!keep) {
                        skippedThisPage++
                        continue
                    }
                }
                addedThisPage += emitMediaFromTweet(
                    tweet = tweet,
                    mode = mode,
                    seenFiles = seenFiles,
                    onItemFound = onItemFound
                )
            }

            if (skippedThisPage > 0) {
                onProgress("Scanning page $page of @${target.username}…", skippedThisPage)
            }

            val nextCursor = extractBottomCursor(timelineJson)
            if (nextCursor.isNullOrBlank() || nextCursor == cursor) {
                break
            }
            if (tweets.isEmpty()) {
                emptyPages++
                if (emptyPages >= 2) break
            } else {
                emptyPages = 0
            }
            cursor = nextCursor
            if (addedThisPage == 0 && tweets.isNotEmpty()) {
                onProgress("Page $page scanned (no matching media on page)", 0)
            }
        }
    }

    private fun emitMediaFromTweet(
        tweet: ParsedTweet,
        mode: ScanMode,
        seenFiles: MutableSet<String>,
        onItemFound: (MediaItem) -> Unit
    ): Int {
        var added = 0
        tweet.mediaItems.forEachIndexed { index, raw ->
            val kindMatch = when (mode) {
                ScanMode.ALL -> true
                ScanMode.PHOTO -> raw.kind == MediaKind.PHOTO
                ScanMode.VIDEO -> raw.kind == MediaKind.VIDEO
            }
            if (!kindMatch) return@forEachIndexed

            val fileName = "${tweet.tweetId}_${index + 1}.${raw.extension}"
            if (seenFiles.add(fileName)) {
                onItemFound(
                    MediaItem(
                        url = raw.downloadUrl,
                        thumbnailUrl = raw.thumbnailUrl,
                        kind = raw.kind,
                        fileName = fileName,
                        tweetId = tweet.tweetId,
                        owner = tweet.authorScreenName.ifBlank { "x" },
                        isGif = raw.isGif
                    )
                )
                added++
            }
        }
        return added
    }

    private fun executeGraphQlWithRefresh(
        authToken: String,
        initialCt0: String,
        endpoint: String,
        variables: JSONObject,
        features: JSONObject,
        fieldToggles: JSONObject
    ): JSONObject {
        return try {
            executeGraphQl(authToken, initialCt0, endpoint, variables, features, fieldToggles)
        } catch (e: HttpStatusException) {
            if (e.code == 403 && settingsStore.ct0Override.isBlank()) {
                val refreshedCt0 = resolveCt0(authToken, forceRefresh = true)
                executeGraphQl(authToken, refreshedCt0, endpoint, variables, features, fieldToggles)
            } else {
                throw e
            }
        }
    }

    private fun executeGraphQl(
        authToken: String,
        ct0: String,
        endpoint: String,
        variables: JSONObject,
        features: JSONObject,
        fieldToggles: JSONObject
    ): JSONObject {
        val urlBuilder = endpoint.toHttpUrl().newBuilder()
            .addQueryParameter("variables", variables.toString())
            .addQueryParameter("features", features.toString())
        if (fieldToggles.length() > 0) {
            urlBuilder.addQueryParameter("fieldToggles", fieldToggles.toString())
        }

        val request = Request.Builder()
            .url(urlBuilder.build())
            .header("Authorization", "Bearer $BEARER_TOKEN")
            .header("x-csrf-token", ct0)
            .header("x-twitter-active-user", "yes")
            .header("x-twitter-auth-type", "OAuth2Session")
            .header("x-twitter-client-language", "en")
            .header("Cookie", "auth_token=$authToken; ct0=$ct0")
            .header("User-Agent", USER_AGENT)
            .header("Accept", "*/*")
            .header("Referer", "https://x.com/")
            .build()

        httpClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val hint = when (response.code) {
                    401 -> "Unauthorized (401). Your auth_token may be expired."
                    403 -> "Forbidden (403). Verify auth_token and ct0 cookies."
                    404 -> "Not found (404). X may have updated the GraphQL query ID."
                    429 -> "Rate limited by X (429). Wait a minute and try again."
                    else -> "X API error HTTP ${response.code}."
                }
                throw HttpStatusException(response.code, hint)
            }
            return JSONObject(body)
        }
    }

    private fun extractTweetsFromJson(root: JSONObject): List<ParsedTweet> {
        val results = LinkedHashMap<String, ParsedTweet>()
        walkForTweets(root, results)
        return results.values.toList()
    }

    private fun walkForTweets(node: Any?, out: MutableMap<String, ParsedTweet>) {
        when (node) {
            is JSONObject -> {
                if (node.optString("__typename") == "Tweet" || (node.has("rest_id") && node.has("legacy"))) {
                    val tweet = parseTweetObject(node)
                    if (tweet != null && tweet.mediaItems.isNotEmpty()) {
                        out.putIfAbsent(tweet.tweetId, tweet)
                    }
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    // Avoid recursing into retweeted/quoted nested media when parsing owner's media timeline
                    if (key == "quoted_status_result" || key == "retweeted_status_result") continue
                    walkForTweets(node.opt(key), out)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    walkForTweets(node.opt(i), out)
                }
            }
        }
    }

    private fun parseTweetObject(obj: JSONObject): ParsedTweet? {
        val legacy = obj.optJSONObject("legacy") ?: return null
        val tweetId = obj.optString("rest_id").ifBlank { legacy.optString("id_str") }
        if (tweetId.isBlank()) return null

        val userLegacy = obj
            .optJSONObject("core")
            ?.optJSONObject("user_results")
            ?.optJSONObject("result")
            ?.optJSONObject("legacy")
        val authorScreenName = userLegacy?.optString("screen_name").orEmpty()

        val isRetweet = legacy.has("retweeted_status_result") || legacy.optBoolean("retweeted", false) && legacy.has("retweeted_status_id_str")
        val isQuote = legacy.optBoolean("is_quote_status", false) && obj.has("quoted_status_result")

        val extEntities = legacy.optJSONObject("extended_entities") ?: legacy.optJSONObject("entities")
        val mediaArray = extEntities?.optJSONArray("media") ?: return null

        val mediaItems = mutableListOf<RawMedia>()
        for (i in 0 until mediaArray.length()) {
            val m = mediaArray.optJSONObject(i) ?: continue
            val type = m.optString("type")
            if (type == "photo") {
                val baseUrl = m.optString("media_url_https").ifBlank { m.optString("media_url") }
                if (baseUrl.isBlank()) continue
                val ext = baseUrl.substringAfterLast('.', "jpg").substringBefore('?').lowercase()
                    .takeIf { it in setOf("jpg", "jpeg", "png", "webp") } ?: "jpg"
                val cleanBase = baseUrl.substringBeforeLast('.')
                mediaItems.add(
                    RawMedia(
                        kind = MediaKind.PHOTO,
                        downloadUrl = "$cleanBase?format=$ext&name=orig",
                        thumbnailUrl = "$cleanBase?format=$ext&name=small",
                        extension = if (ext == "jpeg") "jpg" else ext,
                        isGif = false
                    )
                )
            } else if (type == "video" || type == "animated_gif") {
                val variants = m.optJSONObject("video_info")?.optJSONArray("variants") ?: continue
                var bestUrl = ""
                var bestBitrate = -1L
                for (v in 0 until variants.length()) {
                    val variant = variants.optJSONObject(v) ?: continue
                    val contentType = variant.optString("content_type")
                    if (contentType == "video/mp4") {
                        val bitrate = variant.optLong("bitrate", 0L)
                        val vUrl = variant.optString("url")
                        if (vUrl.isNotBlank() && bitrate >= bestBitrate) {
                            bestBitrate = bitrate
                            bestUrl = vUrl
                        }
                    }
                }
                if (bestUrl.isBlank()) continue
                val thumbUrl = m.optString("media_url_https").ifBlank { bestUrl }
                mediaItems.add(
                    RawMedia(
                        kind = MediaKind.VIDEO,
                        downloadUrl = bestUrl,
                        thumbnailUrl = thumbUrl,
                        extension = "mp4",
                        isGif = type == "animated_gif"
                    )
                )
            }
        }

        if (mediaItems.isEmpty()) return null

        return ParsedTweet(
            tweetId = tweetId,
            authorScreenName = authorScreenName,
            conversationId = legacy.optString("conversation_id_str"),
            replyId = legacy.optString("in_reply_to_status_id_str"),
            replyToScreenName = legacy.optString("in_reply_to_screen_name"),
            fullText = legacy.optString("full_text"),
            isRetweet = isRetweet,
            isQuote = isQuote,
            mediaItems = mediaItems
        )
    }

    private fun extractBottomCursor(root: JSONObject): String? {
        return walkForCursor(root)
    }

    private fun walkForCursor(node: Any?): String? {
        when (node) {
            is JSONObject -> {
                if (node.optString("cursorType").equals("Bottom", ignoreCase = true)) {
                    val value = node.optString("value")
                    if (value.isNotBlank()) return value
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val found = walkForCursor(node.opt(keys.next()))
                    if (found != null) return found
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val found = walkForCursor(node.opt(i))
                    if (found != null) return found
                }
            }
        }
        return null
    }

    private data class RawMedia(
        val kind: MediaKind,
        val downloadUrl: String,
        val thumbnailUrl: String,
        val extension: String,
        val isGif: Boolean
    )

    private data class ParsedTweet(
        val tweetId: String,
        val authorScreenName: String,
        val conversationId: String,
        val replyId: String,
        val replyToScreenName: String,
        val fullText: String,
        val isRetweet: Boolean,
        val isQuote: Boolean,
        val mediaItems: List<RawMedia>
    )

    private class HttpStatusException(val code: Int, message: String) : IOException(message)

    companion object {
        private const val BEARER_TOKEN =
            "AAAAAAAAAAAAAAAAAAAAANRILgAAAAAAnNwIzUejRCOuH5E6I8xnZz4puTs%3D1Zv7ttfk8LF81IUq16cHjhLTvJu4FA33AGWWjCpTnA"
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        private const val USER_BY_SCREEN_NAME_ENDPOINT =
            "https://x.com/i/api/graphql/xmU6X_CKVnQ5lSrCbAmJsg/UserByScreenName"
        private const val USER_MEDIA_ENDPOINT =
            "https://x.com/i/api/graphql/dexO_2tohK86JDudXXG3Yw/UserMedia"
        private const val TWEET_DETAIL_ENDPOINT =
            "https://x.com/i/api/graphql/nBS-WpgA6ZG0CyNHD517JQ/TweetDetail"

        private val CT0_COOKIE_REGEX = Regex("""ct0=([^;\s]+)""")

        private val USER_FEATURES = JSONObject().apply {
            put("hidden_profile_subscriptions_enabled", true)
            put("rweb_tipjar_consumption_enabled", true)
            put("responsive_web_graphql_exclude_directive_enabled", true)
            put("verified_phone_label_enabled", false)
            put("subscriptions_verification_info_is_identity_verified_enabled", true)
            put("subscriptions_verification_info_verified_since_enabled", true)
            put("highlights_tweets_tab_ui_enabled", true)
            put("responsive_web_twitter_article_notes_tab_enabled", true)
            put("subscriptions_feature_can_gift_premium", true)
            put("creator_subscriptions_tweet_preview_api_enabled", true)
            put("responsive_web_graphql_skip_user_profile_image_extensions_enabled", false)
            put("responsive_web_graphql_timeline_navigation_enabled", true)
        }

        private val USER_FIELD_TOGGLES = JSONObject().apply {
            put("withAuxiliaryUserLabels", false)
        }

        private val TWEET_DETAIL_FIELD_TOGGLES = JSONObject().apply {
            put("withArticleRichContentState", true)
            put("withArticlePlainText", false)
            put("withGrokAnalyze", false)
            put("withDisallowedReplyControls", false)
        }

        private val DEFAULT_FEATURES = JSONObject().apply {
            put("rweb_tipjar_consumption_enabled", true)
            put("responsive_web_graphql_exclude_directive_enabled", true)
            put("verified_phone_label_enabled", false)
            put("creator_subscriptions_tweet_preview_api_enabled", true)
            put("responsive_web_graphql_timeline_navigation_enabled", true)
            put("responsive_web_graphql_skip_user_profile_image_extensions_enabled", false)
            put("communities_web_enable_tweet_community_results_fetch", true)
            put("c9s_tweet_anatomy_moderator_badge_enabled", true)
            put("articles_preview_enabled", true)
            put("responsive_web_edit_tweet_api_enabled", true)
            put("graphql_is_translatable_rweb_tweet_is_translatable_enabled", true)
            put("view_counts_everywhere_api_enabled", true)
            put("longform_notetweets_consumption_enabled", true)
            put("responsive_web_twitter_article_tweet_consumption_enabled", true)
            put("tweet_awards_web_tipping_enabled", false)
            put("creator_subscriptions_quote_tweet_preview_enabled", false)
            put("freedom_of_speech_not_reach_fetch_enabled", true)
            put("standardized_nudges_misinfo", true)
            put("tweet_with_visibility_results_prefer_gql_limited_actions_policy_enabled", true)
            put("rweb_video_timestamps_enabled", true)
            put("longform_notetweets_rich_text_read_enabled", true)
            put("longform_notetweets_inline_media_enabled", true)
            put("responsive_web_enhance_cards_enabled", false)
        }
    }
}

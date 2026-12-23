package com.xmediasaver.app

import com.xmediasaver.app.data.OwnPostFilter
import com.xmediasaver.app.data.XUrlParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class XParserTest {

    @Test
    fun parsesProfileUrlsAndHandles() {
        val fromFull = XUrlParser.parse("https://x.com/NASA/media")
        assertNotNull(fromFull)
        assertEquals("NASA", fromFull?.username)
        assertNull(fromFull?.tweetId)
        assertFalse(fromFull!!.isPost)

        val fromHandle = XUrlParser.parse("@nasa_webb")
        assertEquals("nasa_webb", fromHandle?.username)
        assertNull(fromHandle?.tweetId)

        val fromMobile = XUrlParser.parse("https://mobile.twitter.com/jack?lang=en")
        assertEquals("jack", fromMobile?.username)
    }

    @Test
    fun parsesPostUrl() {
        val post = XUrlParser.parse("https://x.com/NASA/status/1234567890123456789?s=20")
        assertNotNull(post)
        assertEquals("NASA", post?.username)
        assertEquals("1234567890123456789", post?.tweetId)
        assertTrue(post!!.isPost)
    }

    @Test
    fun rejectsInvalidLinks() {
        assertNull(XUrlParser.parse(""))
        assertNull(XUrlParser.parse("https://example.com/user"))
    }

    @Test
    fun filtersOwnPostsCorrectly() {
        // Regular own post -> keep
        assertTrue(
            OwnPostFilter.isOwnPost(
                authorScreenName = "Alice",
                ownerLower = "alice",
                isRetweet = false,
                isQuote = false,
                tweetId = "100",
                conversationId = "100",
                replyId = "",
                replyToScreenName = "",
                fullText = "Nice sunset"
            )
        )

        // Self-reply thread -> keep
        assertTrue(
            OwnPostFilter.isOwnPost(
                authorScreenName = "alice",
                ownerLower = "alice",
                isRetweet = false,
                isQuote = false,
                tweetId = "101",
                conversationId = "100",
                replyId = "100",
                replyToScreenName = "alice",
                fullText = "Part 2"
            )
        )

        // Retweet -> skip
        assertFalse(
            OwnPostFilter.isOwnPost(
                authorScreenName = "alice",
                ownerLower = "alice",
                isRetweet = true,
                isQuote = false,
                tweetId = "102",
                conversationId = "102",
                replyId = "",
                replyToScreenName = "",
                fullText = ""
            )
        )

        // Reply to someone else -> skip
        assertFalse(
            OwnPostFilter.isOwnPost(
                authorScreenName = "alice",
                ownerLower = "alice",
                isRetweet = false,
                isQuote = false,
                tweetId = "103",
                conversationId = "99",
                replyId = "99",
                replyToScreenName = "bob",
                fullText = "@bob cool photo"
            )
        )
    }
}

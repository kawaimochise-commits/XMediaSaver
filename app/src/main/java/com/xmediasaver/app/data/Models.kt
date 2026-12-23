package com.xmediasaver.app.data

enum class MediaKind(val folderName: String, val label: String) {
    PHOTO("photos", "Photo"),
    VIDEO("videos", "Video")
}

enum class ScanMode(val label: String) {
    ALL("All media"),
    PHOTO("Photos only"),
    VIDEO("Videos only")
}

data class MediaItem(
    val url: String,
    val thumbnailUrl: String,
    val kind: MediaKind,
    val fileName: String,
    val tweetId: String,
    val owner: String,
    val isGif: Boolean = false
)

data class ParsedTarget(
    val username: String,
    val tweetId: String? = null
) {
    val isPost: Boolean get() = !tweetId.isNullOrBlank()
    val canonicalUrl: String
        get() = if (isPost) "https://x.com/$username/status/$tweetId" else "https://x.com/$username/media"
}

data class ScanState(
    val running: Boolean = false,
    val targetUser: String = "",
    val mode: ScanMode = ScanMode.ALL,
    val items: List<MediaItem> = emptyList(),
    val skipped: Int = 0,
    val note: String = "",
    val error: String = "",
    val finished: Boolean = false
) {
    val photoCount: Int get() = items.count { it.kind == MediaKind.PHOTO }
    val videoCount: Int get() = items.count { it.kind == MediaKind.VIDEO }
}

enum class DownloadStatus {
    PENDING,
    DOWNLOADING,
    COMPLETED,
    SKIPPED,
    FAILED
}

data class DownloadTaskItem(
    val media: MediaItem,
    val status: DownloadStatus = DownloadStatus.PENDING,
    val progress: Float = 0f,
    val bytesRead: Long = 0L,
    val totalBytes: Long = 0L,
    val error: String = ""
)

data class DownloadState(
    val running: Boolean = false,
    val folder: String = "",
    val done: Int = 0,
    val skipped: Int = 0,
    val failed: Int = 0,
    val total: Int = 0,
    val tasks: List<DownloadTaskItem> = emptyList(),
    val completedHistory: List<String> = emptyList()
)

data class AppSettings(
    val hasAuthToken: Boolean = false,
    val ct0Override: String = "",
    val workers: Int = 6,
    val ownPostsOnly: Boolean = true,
    val skipExisting: Boolean = true,
    val maxPages: Int = 40
)

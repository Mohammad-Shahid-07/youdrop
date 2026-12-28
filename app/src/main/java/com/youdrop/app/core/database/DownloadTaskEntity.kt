package com.youdrop.app.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class TaskStatus {
    PENDING,
    EXPANDING,
    DOWNLOADING,
    MERGING,
    PAUSED,
    COMPLETED,
    FAILED,
    CANCELLED
}

@Entity(
    tableName = "download_tasks",
    indices = [
        Index(value = ["status"]),
        Index(value = ["playlistId"]),
        Index(value = ["createdAt"])
    ]
)
data class DownloadTaskEntity(
    @PrimaryKey
    val id: String,
    val url: String,
    val videoId: String? = null,
    val title: String,
    val author: String? = null,
    val thumbnailUrl: String? = null,
    val isAudioOnly: Boolean = false,
    /** Video/audio runtime in seconds; 0 means unknown and hides the thumbnail length badge. */
    @ColumnInfo(defaultValue = "0")
    val durationSeconds: Long = 0L,
    val targetHeight: Int? = null,
    val formatSelector: String,
    val outputExt: String = "mp4",
    val useAria2c: Boolean = false,
    val playlistId: String? = null,
    val playlistTitle: String? = null,
    val playlistIndex: Int? = null,
    val status: TaskStatus = TaskStatus.PENDING,
    val progressPercent: Float = 0f,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedText: String = "",
    val etaSeconds: Long = -1L,
    val outputFileUri: String? = null,
    val outputFilePath: String? = null,
    val errorMessage: String? = null,
    val cutSponsor: Boolean = false,
    val sponsorSegmentsJson: String? = null,
    val embedSubtitles: Boolean = false,
    val embedChapters: Boolean = false,
    /** yt-dlp `--sub-langs` list captured when the task was queued (null defaults to exact English codes). */
    val subtitleLanguages: String? = null,
    /** Allow automatic captions as fallback when manual English subtitles are missing. */
    @ColumnInfo(defaultValue = "1")
    val writeAutoSubtitles: Boolean = true,
    /** Save a validated WebVTT sidecar file next to the media instead of embedding subtitles. */
    @ColumnInfo(defaultValue = "0")
    val saveSubtitleFile: Boolean = false,
    /** Caption timedtext URL captured at resolution time (manual English preferred, auto fallback). */
    val subtitleUrl: String? = null,
    val subtitleLanguage: String? = null,
    @ColumnInfo(defaultValue = "0")
    val subtitleIsAuto: Boolean = false,
    /** True only after a subtitle was actually embedded in the media or its .vtt sidecar was exported. */
    @ColumnInfo(defaultValue = "0")
    val subtitlesAttached: Boolean = false,
    val downloadFolder: String? = null,
    val resolvedVideoStreamUrl: String? = null,
    val resolvedAudioStreamUrl: String? = null,
    val directVideoUrl: String? = null,
    val directAudioUrl: String? = null,
    /** Client that minted directVideoUrl / directAudioUrl (VISIONOS/IOS/ANDROID/WEB/WEBVIEW/NEWPIPE). */
    val directVideoClientKey: String? = null,
    val directVideoFormatId: String? = null,
    val directVideoContainer: String? = null,
    val directVideoCodec: String? = null,
    val directAudioClientKey: String? = null,
    val directAudioFormatId: String? = null,
    val directAudioContainer: String? = null,
    val directAudioCodec: String? = null,
    /** Redacted, timestamped resolution/download timeline persisted for the debug export. */
    @ColumnInfo(defaultValue = "")
    val diagnosticsLog: String = "",
    val isDirectMuxed: Boolean = false,
    val videoCodecPreference: String? = null,
    val mergeAudioTrackId: String? = null,
    val mergeAudioTrackName: String? = null,
    val mergeAudioLanguage: String? = null,
    val mergeAudioExtension: String? = null,
    val mergeAudioBitrateKbps: Int? = null,
    val queueGroup: Long = System.currentTimeMillis(),
    val queueIndex: Int = 0,
    val videoBytes: Long = 0L,
    val audioBytes: Long = 0L,
    val activeConnections: Int = 8,
    val segmentProgressCsv: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

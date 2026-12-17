package androidx.media3.common

import android.net.Uri
import android.os.Bundle

/** Version JVM allégée des modèles de données Media3 utilisés par le code de l'application. */
class MediaMetadata private constructor(
    val title: CharSequence?,
    val artist: CharSequence?,
    val albumTitle: CharSequence?,
    val artworkUri: Uri?,
    val extras: Bundle?,
    val isBrowsable: Boolean?,
    val isPlayable: Boolean?,
    val mediaType: Int?,
) {
    fun buildUpon(): Builder = Builder().also {
        it.title = title; it.artist = artist; it.albumTitle = albumTitle; it.artworkUri = artworkUri
        it.extras = extras; it.isBrowsable = isBrowsable; it.isPlayable = isPlayable; it.mediaType = mediaType
    }

    class Builder {
        internal var title: CharSequence? = null
        internal var artist: CharSequence? = null
        internal var albumTitle: CharSequence? = null
        internal var artworkUri: Uri? = null
        internal var extras: Bundle? = null
        internal var isBrowsable: Boolean? = null
        internal var isPlayable: Boolean? = null
        internal var mediaType: Int? = null

        fun setTitle(v: CharSequence?): Builder { title = v; return this }
        fun setArtist(v: CharSequence?): Builder { artist = v; return this }
        fun setAlbumTitle(v: CharSequence?): Builder { albumTitle = v; return this }
        fun setArtworkUri(v: Uri?): Builder { artworkUri = v; return this }
        fun setExtras(v: Bundle?): Builder { extras = v; return this }
        fun setIsBrowsable(v: Boolean?): Builder { isBrowsable = v; return this }
        fun setIsPlayable(v: Boolean?): Builder { isPlayable = v; return this }
        fun setMediaType(v: Int?): Builder { mediaType = v; return this }
        fun build(): MediaMetadata = MediaMetadata(title, artist, albumTitle, artworkUri, extras, isBrowsable, isPlayable, mediaType)
    }

    override fun equals(other: Any?): Boolean = other is MediaMetadata &&
        title?.toString() == other.title?.toString() && artist?.toString() == other.artist?.toString() &&
        albumTitle?.toString() == other.albumTitle?.toString() && artworkUri == other.artworkUri &&
        extras === other.extras && isBrowsable == other.isBrowsable && isPlayable == other.isPlayable && mediaType == other.mediaType

    override fun hashCode(): Int {
        var h = title?.toString().hashCode()
        h = 31 * h + artist?.toString().hashCode()
        h = 31 * h + (artworkUri?.hashCode() ?: 0)
        h = 31 * h + (mediaType ?: 0)
        return h
    }

    companion object {
        val EMPTY: MediaMetadata = Builder().build()
        const val MEDIA_TYPE_MIXED = 0
        const val MEDIA_TYPE_MUSIC = 1
        const val MEDIA_TYPE_FOLDER_MIXED = 10
    }
}

class MediaItem private constructor(
    val mediaId: String,
    val localConfiguration: LocalConfiguration?,
    val mediaMetadata: MediaMetadata,
) {
    class LocalConfiguration(val uri: Uri, val mimeType: String?)

    class Builder {
        private var mediaId: String = DEFAULT_MEDIA_ID
        private var uri: Uri? = null
        private var mimeType: String? = null
        private var metadata: MediaMetadata = MediaMetadata.EMPTY

        fun setMediaId(id: String): Builder { mediaId = id; return this }
        fun setUri(value: Uri?): Builder { uri = value; return this }
        fun setUri(value: String?): Builder { uri = value?.let { Uri.parse(it) }; return this }
        fun setMimeType(value: String?): Builder { mimeType = value; return this }
        fun setMediaMetadata(value: MediaMetadata): Builder { metadata = value; return this }
        fun build(): MediaItem = MediaItem(mediaId, uri?.let { LocalConfiguration(it, mimeType) }, metadata)
    }

    fun buildUpon(): Builder = Builder().setMediaId(mediaId)
        .setUri(localConfiguration?.uri).setMimeType(localConfiguration?.mimeType).setMediaMetadata(mediaMetadata)

    override fun equals(other: Any?): Boolean = other is MediaItem && mediaId == other.mediaId &&
        localConfiguration?.uri == other.localConfiguration?.uri && mediaMetadata == other.mediaMetadata

    override fun hashCode(): Int = 31 * mediaId.hashCode() + (localConfiguration?.uri?.hashCode() ?: 0)

    companion object {
        const val DEFAULT_MEDIA_ID = ""
        @JvmStatic fun fromUri(uri: String): MediaItem = Builder().setUri(uri).build()
        @JvmStatic fun fromUri(uri: Uri): MediaItem = Builder().setUri(uri).build()
    }
}

class PlaybackParameters(val speed: Float, val pitch: Float) {
    constructor(speed: Float) : this(speed, 1f)
}

open class PlaybackException(message: String?, cause: Throwable? = null, val errorCode: Int = 0) : Exception(message, cause)

object MimeTypes {
    const val APPLICATION_M3U8 = "application/x-mpegURL"
    const val APPLICATION_MPD = "application/dash+xml"
}

/** Marqueur d'un lecteur (ici : DesktopPlayer) pour les écouteurs de Player.Listener. */
interface Player {
    class Events

    interface Listener {
        fun onEvents(player: Player, events: Events) {}
        fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {}
        fun onPlayerError(error: PlaybackException) {}
        fun onIsPlayingChanged(isPlaying: Boolean) {}
        fun onPlaybackStateChanged(playbackState: Int) {}
    }

    companion object {
        const val STATE_IDLE = 1
        const val STATE_BUFFERING = 2
        const val STATE_READY = 3
        const val STATE_ENDED = 4
        const val MEDIA_ITEM_TRANSITION_REASON_AUTO = 0
        const val MEDIA_ITEM_TRANSITION_REASON_REPEAT = 1
        const val MEDIA_ITEM_TRANSITION_REASON_SEEK = 2
        const val MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED = 3
    }
}

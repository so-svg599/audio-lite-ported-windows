package com.so.svg599.musique

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import org.json.JSONObject
import java.io.File

/** Source locale : parcourt les dossiers de musique choisis (par défaut « Musique ») et lit les tags (jaudiotagger). */
object LocalLibrary {
    val EXTENSIONS = setOf("mp3", "m4a", "aac", "flac", "ogg", "opus", "wav", "wma", "aiff", "aif", "ape", "wv", "mp2", "mid", "midi")
    private const val MAX_FILES = 50_000

    fun folders(context: Context): List<File> {
        val saved = context.getSharedPreferences("player_settings", Context.MODE_PRIVATE).getStringSet("music_folders", null)
        val list = saved?.map(::File)?.filter { it.isDirectory }.orEmpty()
        return list.ifEmpty { listOf(AppPaths.musicDir) }
    }

    fun tracks(context: Context): List<MediaItem> {
        java.util.logging.Logger.getLogger("org.jaudiotagger").level = java.util.logging.Level.OFF
        val cacheFile = File(AppPaths.dataDir, "local_tags_cache.json")
        val cache = runCatching { JSONObject(cacheFile.readText()) }.getOrDefault(JSONObject())
        val fresh = JSONObject()
        val files = ArrayList<File>()
        folders(context).forEach { root ->
            runCatching {
                root.walkTopDown().onEnter { it.name != "\$RECYCLE.BIN" && !it.name.startsWith(".") }
                    .filter { it.isFile && it.extension.lowercase() in EXTENSIONS }
                    .take(MAX_FILES - files.size).forEach { files.add(it) }
            }
        }
        val out = files.map { f ->
            val key = f.absolutePath
            val stamp = f.lastModified()
            val cached = cache.optJSONObject(key)?.takeIf { it.optLong("m") == stamp }
            val info = cached ?: readTags(f, stamp)
            fresh.put(key, info)
            MediaItem.Builder()
                .setMediaId("local:$key")
                .setUri(Uri.parse(f.toURI().toString()))
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(info.optString("t").ifBlank { f.nameWithoutExtension })
                        .setArtist(info.optString("a").ifBlank { "Artiste inconnu" })
                        .setAlbumTitle(info.optString("al").takeIf { it.isNotBlank() })
                        .setIsBrowsable(false)
                        .setIsPlayable(true)
                        .build()
                ).build()
        }.sortedBy { it.mediaMetadata.title?.toString()?.lowercase() }
        runCatching { cacheFile.writeText(fresh.toString()) }
        return out
    }

    private fun readTags(f: File, stamp: Long): JSONObject {
        val o = JSONObject().put("m", stamp)
        runCatching {
            val tag = org.jaudiotagger.audio.AudioFileIO.read(f).tag
            if (tag != null) {
                o.put("t", tag.getFirst(org.jaudiotagger.tag.FieldKey.TITLE).orEmpty())
                o.put("a", tag.getFirst(org.jaudiotagger.tag.FieldKey.ARTIST).orEmpty())
                o.put("al", tag.getFirst(org.jaudiotagger.tag.FieldKey.ALBUM).orEmpty())
            }
        }
        return o
    }

    /** Pochette intégrée au fichier (ID3, MP4, FLAC...), ou null. */
    fun embeddedArtwork(file: File): ByteArray? = runCatching {
        org.jaudiotagger.audio.AudioFileIO.read(file).tag?.firstArtwork?.binaryData
    }.getOrNull()
}

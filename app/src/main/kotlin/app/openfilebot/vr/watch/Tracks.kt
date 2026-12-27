package app.openfilebot.vr.watch

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Tracks
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import java.util.Locale

/** Track lists as a person reads them. */
@OptIn(UnstableApi::class)
internal object TrackNames {

    fun of(tracks: Tracks, type: Int): List<Track> {
        val found = tracks.groups.filter { it.type == type }.flatMap { group ->
            (0 until group.length).map { index ->
                val format = group.getTrackFormat(index)
                Track(
                    label = nameOf(format),
                    detail = if (type == C.TRACK_TYPE_AUDIO) soundOf(format) else null,
                    group = group,
                    index = index,
                    selected = group.isTrackSelected(index),
                    playable = group.isTrackSupported(index, /* allowExceedsCapabilities = */ true),
                )
            }
        }
        // Two tracks called "English" have to be told apart, or one of them cannot be remembered.
        val repeated = found.groupingBy { it.label }.eachCount()
        val seen = HashMap<String, Int>()
        return found.map { track ->
            if ((repeated[track.label] ?: 0) < 2) return@map track
            val number = (seen[track.label] ?: 0) + 1
            seen[track.label] = number
            track.copy(label = "${track.label} $number")
        }
    }

    private fun nameOf(format: Format): String {
        val language = format.language
            ?.takeIf { it.isNotBlank() && it != C.LANGUAGE_UNDETERMINED }
            ?.let { Locale.forLanguageTag(it).displayLanguage.takeIf(String::isNotBlank) }
        val own = format.label?.trim()?.takeIf { it.isNotEmpty() && !it.equals(language, ignoreCase = true) }
        return listOfNotNull(language, own).joinToString(" · ").ifEmpty { "Not named" }
    }

    /** `Dolby Digital · 5.1 · 48 kHz` (requirement A-01). */
    private fun soundOf(format: Format): String? {
        val codec = when (format.sampleMimeType) {
            MimeTypes.AUDIO_AAC -> "AAC"
            MimeTypes.AUDIO_AC3 -> "Dolby Digital"
            MimeTypes.AUDIO_E_AC3 -> "Dolby Digital Plus"
            MimeTypes.AUDIO_E_AC3_JOC -> "Dolby Atmos"
            MimeTypes.AUDIO_AC4 -> "Dolby AC-4"
            MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD, MimeTypes.AUDIO_DTS_EXPRESS -> "DTS"
            MimeTypes.AUDIO_TRUEHD -> "Dolby TrueHD"
            MimeTypes.AUDIO_OPUS -> "Opus"
            MimeTypes.AUDIO_VORBIS -> "Vorbis"
            MimeTypes.AUDIO_FLAC -> "FLAC"
            MimeTypes.AUDIO_MPEG -> "MP3"
            else -> format.sampleMimeType?.substringAfter('/')?.uppercase(Locale.US)
        }
        val channels = when (format.channelCount) {
            Format.NO_VALUE, 0 -> null
            1 -> "Mono"
            2 -> "Stereo"
            6 -> "5.1"
            8 -> "7.1"
            else -> "${format.channelCount} channels"
        }
        val rate = format.sampleRate.takeIf { it > 0 }?.let { hertz ->
            if (hertz % 1000 == 0) "${hertz / 1000} kHz" else String.format(Locale.US, "%.1f kHz", hertz / 1000f)
        }
        return listOfNotNull(codec, channels, rate).joinToString(" · ").ifEmpty { null }
    }

    /** Two languages at once come as two cues and stack as two lines, lowest last. */
    fun captionsOf(cues: List<Cue>): Captions {
        val lines = cues.filter { it.bitmap == null }
            .sortedBy { if (it.lineType == Cue.LINE_TYPE_FRACTION && it.line != Cue.DIMEN_UNSET) it.line else 1f }
            .mapNotNull { it.text?.toString()?.trim()?.takeIf(String::isNotEmpty) }
            .distinct()
        val pictures = cues.mapNotNull { cue ->
            val bitmap = cue.bitmap ?: return@mapNotNull null
            val width = cue.size.takeIf { it != Cue.DIMEN_UNSET } ?: 0.6f
            val height = cue.bitmapHeight.takeIf { it != Cue.DIMEN_UNSET }
                // Unknown height: keep the drawing's shape inside a 16:9 picture.
                ?: (width * bitmap.height / bitmap.width.coerceAtLeast(1) * 16f / 9f)
            val x = cue.position.takeIf { it != Cue.DIMEN_UNSET } ?: 0.5f
            val y = cue.line.takeIf { it != Cue.DIMEN_UNSET } ?: 0.9f
            CaptionPicture(
                bitmap = bitmap,
                left = (x - width * anchored(cue.positionAnchor, unset = 0.5f)).coerceIn(0f, 1f),
                top = (y - height * anchored(cue.lineAnchor, unset = 0f)).coerceIn(0f, 1f),
                width = width.coerceIn(0.01f, 1f),
                height = height.coerceIn(0.01f, 1f),
            )
        }
        return Captions(lines, pictures)
    }

    private fun anchored(anchor: Int, unset: Float): Float = when (anchor) {
        Cue.ANCHOR_TYPE_START -> 0f
        Cue.ANCHOR_TYPE_MIDDLE -> 0.5f
        Cue.ANCHOR_TYPE_END -> 1f
        else -> unset
    }
}

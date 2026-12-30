package com.kaaldhwani.antar.model

import android.util.JsonReader
import android.util.MalformedJsonException
import java.io.IOException
import java.io.InputStream

/**
 * Tells [each] the name of every tensor and of the file that holds it, from a model.safetensors.index.json.
 * It has up to 120,000 entries. So it is read as it comes: a search with a pattern took minutes on Android, which copies
 * the whole text for every match.
 */
internal fun readShardIndex(input: InputStream, each: (tensor: String, file: String) -> Unit) {
    try {
        JsonReader(input.bufferedReader()).use { r ->
            r.beginObject()
            while (r.hasNext()) {
                if (r.nextName() != "weight_map") {
                    r.skipValue()
                    continue
                }
                r.beginObject()
                while (r.hasNext()) each(r.nextName(), r.nextString())
                r.endObject()
            }
        }
    } catch (e: MalformedJsonException) {
        throw IOException("The model's index can't be read.", e)
    } catch (e: IllegalStateException) {
        throw IOException("The model's index can't be read.", e)
    }
}

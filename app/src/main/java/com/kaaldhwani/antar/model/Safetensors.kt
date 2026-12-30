package com.kaaldhwani.antar.model

import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.json.JSONException
import org.json.JSONObject

/** Where a tensor's bytes sit in its file. */
data class TensorSpan(
    val name: String,
    val start: Long,
    val end: Long,
    val type: String = "",
    val shape: List<Int> = emptyList()
)

class TensorFile(val facts: Map<String, String>, val tensors: List<TensorSpan>)

object Safetensors {
    private const val MAX_HEADER = 64L shl 20

    fun spans(file: File) = read(file).tensors

    fun read(file: File): TensorFile = read(file.inputStream(), file.name)

    /** Reads only the beginning, where the names, types and places of all tensors are. */
    fun read(input: InputStream, name: String): TensorFile = DataInputStream(input.buffered()).use { s ->
        val len = ByteArray(8).also(s::readFully).let { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).long }
        if (len !in 2..MAX_HEADER) throw IOException("$name has no readable header")
        val header = try {
            JSONObject(ByteArray(len.toInt()).also(s::readFully).decodeToString())
        } catch (e: JSONException) {
            throw IOException("$name has no readable header", e)
        }
        val base = 8 + len
        val facts = header.optJSONObject("__metadata__")
        TensorFile(
            facts?.keys()?.asSequence()?.associateWith { facts.get(it).toString() }.orEmpty(),
            header.keys().asSequence().filter { it != "__metadata__" }.map { name ->
                val t = header.getJSONObject(name)
                val at = t.getJSONArray("data_offsets")
                val shape = t.getJSONArray("shape")
                TensorSpan(
                    name,
                    base + at.getLong(0),
                    base + at.getLong(1),
                    t.getString("dtype"),
                    List(shape.length(), shape::getInt)
                )
            }.toList()
        )
    }
}

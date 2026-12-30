package com.kaaldhwani.antar.model

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.kaaldhwani.antar.models.ModelOrigin
import com.kaaldhwani.antar.openPicked
import java.io.IOException
import java.io.InputStream

/** A model whose files the person picked on this phone. They are copied in; the picked ones stay as they are. */
class PickedModel private constructor(
    override val name: String,
    override val place: String,
    private val picked: Map<String, Picked>,
    private val open: (Uri) -> InputStream
) : ModelOrigin {
    private class Picked(val uri: Uri, val size: Long)

    override val page = null
    override val licence = ""
    override val baseUrl = ""
    override val files = picked.mapValues { it.value.size }

    override fun text(name: String): String {
        val f = picked.getValue(name)
        if (f.size > MAX_TEXT) throw IOException("$name is too big to be what it says.")
        return open(f.uri).use { it.readBytes().decodeToString() }
    }

    override fun stream(name: String) = open(picked.getValue(name).uri)

    override fun header(name: String) = Safetensors.read(open(picked.getValue(name).uri), name)

    override fun file(name: String, path: String): ModelFile {
        val f = picked.getValue(path)
        if (f.size <= 0) {
            throw IOException(
                "Android doesn't say how big $path is. Copy the model into the phone's own storage first."
            )
        }
        return ModelFile(name, f.size, remote = f.uri.toString())
    }

    companion object {
        private const val MAX_TEXT = 64_000_000L
        private const val READ = Intent.FLAG_GRANT_READ_URI_PERMISSION
        private val columns = arrayOf(
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_SIZE,
            Document.COLUMN_MIME_TYPE
        )

        /** Everything in a folder, and in the folder for another tokenizer inside it. */
        fun folder(context: Context, tree: Uri): PickedModel = reading {
            context.contentResolver.takePersistableUriPermission(tree, READ)
            val root = DocumentsContract.getTreeDocumentId(tree)
            val found = mutableMapOf<String, Picked>()

            fun list(id: String, before: String) {
                val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
                rows(context, children).forEach { (doc, name, size, type) ->
                    if (type != Document.MIME_TYPE_DIR) {
                        found["$before$name"] =
                            Picked(DocumentsContract.buildDocumentUriUsingTree(tree, doc), size.toLong())
                    } else if (before.isEmpty() && name == "tokenizer-compat") {
                        list(doc, "$name/")
                    }
                }
            }
            list(root, "")
            val name = rows(context, DocumentsContract.buildDocumentUriUsingTree(tree, root)).firstOrNull()?.get(1)
            PickedModel(name ?: UNNAMED, tree.toString(), found) { openPicked(context, it) }
        }

        fun files(context: Context, uris: List<Uri>): PickedModel = reading {
            val found = uris.associate { uri ->
                context.contentResolver.takePersistableUriPermission(uri, READ)
                val (_, name, size) = rows(context, uri).firstOrNull() ?: throw IOException("A file could not be read.")
                name to Picked(uri, size.toLong())
            }
            PickedModel(UNNAMED, uris.map { it.toString() }.sorted().joinToString(), found) { openPicked(context, it) }
        }

        /** Gives back the right to read what was picked, once all of it is copied. */
        fun letGo(context: Context) = context.contentResolver.run {
            persistedUriPermissions.forEach { releasePersistableUriPermission(it.uri, READ) }
        }

        private const val UNNAMED = "Model from this phone"

        /** Id, name, size and type of each document; a size that isn't known is 0. */
        private fun rows(context: Context, uri: Uri): List<List<String>> =
            context.contentResolver.query(uri, columns, null, null, null)?.use { c ->
                buildList {
                    while (c.moveToNext()) {
                        val size = if (c.isNull(2)) 0 else c.getLong(2)
                        add(listOf(c.getString(0), c.getString(1).orEmpty(), "$size", c.getString(3).orEmpty()))
                    }
                }
            } ?: throw IOException("Android did not open what you picked.")

        private fun <T> reading(work: () -> T): T = try {
            work()
        } catch (e: SecurityException) {
            throw IOException("Android did not let Antar read what you picked.", e)
        } catch (e: IllegalArgumentException) {
            throw IOException("Antar can't read that place. Try a folder in the phone's own storage.", e)
        }
    }
}

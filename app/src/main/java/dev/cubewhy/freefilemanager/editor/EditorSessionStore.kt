package dev.cubewhy.freefilemanager.editor

import android.content.Context
import dev.cubewhy.freefilemanager.vfs.VfsUri
import org.json.JSONArray
import org.json.JSONObject
import androidx.core.content.edit

data class PersistedBufferRecord(
    val id: String,
    val uri: VfsUri,
    val name: String,
    val isPinned: Boolean,
    val charset: CharsetOption,
    val lineBreak: LineBreak,
    val indent: IndentConfig,
    val syntaxId: String,
    val softWrap: Boolean,
    val cursorLine: Int,
    val cursorColumn: Int,
    val scrollX: Int,
    val scrollY: Int
)

data class PersistedEditorSession(
    val activeBufferId: String?,
    val buffers: List<PersistedBufferRecord>
)

class EditorSessionStore(context: Context) {
    private val prefs = context.getSharedPreferences("ffm_editor_session", Context.MODE_PRIVATE)

    fun load(): PersistedEditorSession {
        val activeId = prefs.getString(KEY_ACTIVE_ID, null)
        val raw = prefs.getString(KEY_BUFFERS, null)
            ?: return PersistedEditorSession(null, emptyList())

        val records = runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val uriRaw = obj.optString("uri")
                    if (uriRaw.isEmpty()) continue

                    val uri = VfsUri.parse(uriRaw)
                    val name = obj.optString("name").ifEmpty {
                        uri.displayPath().substringAfterLast('/').ifEmpty { "file" }
                    }
                    val charsetId = obj.optString("charsetId", CharsetOption.UTF_8.id)
                    val charset = CharsetOption.ALL.firstOrNull { it.id == charsetId }
                        ?: CharsetOption.fromDetectedName(charsetId)
                    val lineBreak = runCatching {
                        LineBreak.valueOf(obj.optString("lineBreak", LineBreak.LF.name))
                    }.getOrDefault(LineBreak.LF)
                    val indent = IndentConfig(
                        useTabs = obj.optBoolean("indentUseTabs", false),
                        size = obj.optInt("indentSize", 4).coerceIn(1, 16)
                    )
                    val syntaxId = obj.optString("syntaxId")
                        .takeIf { it.isNotEmpty() }
                        ?: SyntaxRegistry.detectForFileName(name).id

                    add(
                        PersistedBufferRecord(
                            id = obj.optString("id").ifEmpty { java.util.UUID.randomUUID().toString() },
                            uri = uri,
                            name = name,
                            isPinned = obj.optBoolean("isPinned", false),
                            charset = charset,
                            lineBreak = lineBreak,
                            indent = indent,
                            syntaxId = syntaxId,
                            softWrap = obj.optBoolean("softWrap", false),
                            cursorLine = obj.optInt("cursorLine", 0).coerceAtLeast(0),
                            cursorColumn = obj.optInt("cursorColumn", 0).coerceAtLeast(0),
                            scrollX = obj.optInt("scrollX", 0).coerceAtLeast(0),
                            scrollY = obj.optInt("scrollY", 0).coerceAtLeast(0)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())

        return PersistedEditorSession(activeBufferId = activeId, buffers = records)
    }

    fun save(activeBufferId: String?, buffers: List<EditorBuffer>) {
        val persistable = buffers.filterNot { it.isUntitled }
        val array = JSONArray()
        persistable.forEach { buf ->
            array.put(
                JSONObject().apply {
                    put("id", buf.id)
                    put("uri", buf.uri.toUriString())
                    put("name", buf.name)
                    put("isPinned", buf.isPinned)
                    put("charsetId", buf.charset.id)
                    put("lineBreak", buf.lineBreak.name)
                    put("indentUseTabs", buf.indent.useTabs)
                    put("indentSize", buf.indent.size)
                    put("syntaxId", buf.syntaxId)
                    put("softWrap", buf.softWrap)
                    put("cursorLine", buf.cursorLine)
                    put("cursorColumn", buf.cursorColumn)
                    put("scrollX", buf.scrollX)
                    put("scrollY", buf.scrollY)
                }
            )
        }
        val resolvedActive = persistable.firstOrNull { it.id == activeBufferId }?.id
            ?: persistable.lastOrNull()?.id

        prefs.edit {
            putString(KEY_ACTIVE_ID, resolvedActive)
                .putString(KEY_BUFFERS, array.toString())
        }
    }

    companion object {
        private const val KEY_ACTIVE_ID = "active_buffer_id"
        private const val KEY_BUFFERS = "buffers"
    }
}
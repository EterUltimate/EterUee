package com.eterultimate.eteruee.data.db.migrations

import android.util.Log
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.SQLiteConnection
import com.eterultimate.eteruee.ai.ui.UIMessage
import com.eterultimate.eteruee.data.db.DatabaseMigrationTracker
import com.eterultimate.eteruee.data.model.conversationPreview
import com.eterultimate.eteruee.utils.JsonInstant
import com.eterultimate.eteruee.utils.replaceLoneSurrogates
import com.eterultimate.eteruee.utils.splitSqliteMergedSurrogates

private const val TAG = "Migration_21_22"

// 往前最多看几个节点找有文字的消息；再往前还找不到就留空，下次保存会话时会重新计算
private const val LOOKBACK_NODES = 8
private const val MAX_PREVIEW_NODE_BYTES = 1_048_576

/**
 * 会话表新增 preview 列（最后一条消息摘要），并给已有会话补上。
 *
 * 之后每次保存会话都会重新计算，这里只处理升级前就存在的会话。
 * 每个会话只按 (conversation_id, node_index) 索引倒序取最后几个节点，不读整段对话。
 */
val Migration_21_22 = object : Migration(21, 22) {
    override fun migrate(db: SupportSQLiteDatabase) {
        Log.i(TAG, "migrate: start migrate from 21 to 22 (conversation preview)")
        DatabaseMigrationTracker.onMigrationStart(21, 22)
        try {
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_message_node_conversation_id_node_index " +
                    "ON message_node (conversation_id, node_index)"
            )
            db.execSQL("DROP INDEX IF EXISTS index_message_node_conversation_id")
            db.execSQL("ALTER TABLE `ConversationEntity` ADD COLUMN `preview` TEXT NOT NULL DEFAULT ''")

            val ids = db.query("SELECT id FROM ConversationEntity").use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
            }
            var filled = 0
            ids.forEach { id ->
                val preview = runCatching { previewOf(db, id) }
                    .onFailure { Log.w(TAG, "migrate: skip conversation $id", it) }
                    .getOrNull()
                    .orEmpty()
                if (preview.isNotEmpty()) {
                    db.execSQL("UPDATE ConversationEntity SET preview = ? WHERE id = ?", arrayOf(preview, id))
                    filled++
                }
            }
            Log.i(TAG, "migrate: migrate from 21 to 22 success ($filled/${ids.size} previews)")
        } finally {
            DatabaseMigrationTracker.onMigrationEnd()
        }
    }

    private fun previewOf(db: SupportSQLiteDatabase, conversationId: String): String {
        // 最新的节点在前，每个节点取当前选中的那条消息
        return db.query(
            "SELECT CASE WHEN length(CAST(messages AS BLOB)) <= $MAX_PREVIEW_NODE_BYTES THEN messages END, " +
                "select_index FROM message_node WHERE conversation_id = ? " +
                "ORDER BY node_index DESC LIMIT $LOOKBACK_NODES",
            arrayOf(conversationId),
        ).use { cursor ->
            val messages = sequence {
                while (cursor.moveToNext()) {
                    if (cursor.isNull(0)) continue
                    val selected = decodeMessages(cursor.getString(0))?.getOrNull(cursor.getInt(1))
                    if (selected != null) yield(selected)
                }
            }
            conversationPreview(messages).replaceLoneSurrogates()
        }
    }

    override fun migrate(db: SQLiteConnection) {
        Log.i(TAG, "migrate: start migrate from 21 to 22 (conversation preview)")
        DatabaseMigrationTracker.onMigrationStart(21, 22)
        try {
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_message_node_conversation_id_node_index " +
                    "ON message_node (conversation_id, node_index)"
            )
            db.execSQL("DROP INDEX IF EXISTS index_message_node_conversation_id")
            db.execSQL("ALTER TABLE `ConversationEntity` ADD COLUMN `preview` TEXT NOT NULL DEFAULT ''")

            val ids = db.query("SELECT id FROM ConversationEntity") { cursor ->
                buildList { while (cursor.step()) add(cursor.getText(0)) }
            }
            var filled = 0
            ids.forEach { id ->
                val preview = runCatching { previewOf(db, id) }
                    .onFailure { Log.w(TAG, "migrate: skip conversation $id", it) }
                    .getOrNull()
                    .orEmpty()
                if (preview.isNotEmpty()) {
                    db.execSQL("UPDATE ConversationEntity SET preview = ? WHERE id = ?", arrayOf(preview, id))
                    filled++
                }
            }
            Log.i(TAG, "migrate: migrate from 21 to 22 success ($filled/${ids.size} previews)")
        } finally {
            DatabaseMigrationTracker.onMigrationEnd()
        }
    }

    private fun previewOf(db: SQLiteConnection, conversationId: String): String {
        // 最新的节点在前，每个节点取当前选中的那条消息
        return db.query(
            "SELECT CASE WHEN length(CAST(messages AS BLOB)) <= $MAX_PREVIEW_NODE_BYTES THEN messages END, " +
                "select_index FROM message_node WHERE conversation_id = ? " +
                "ORDER BY node_index DESC LIMIT $LOOKBACK_NODES",
            arrayOf(conversationId),
        ) { cursor ->
            val messages = sequence {
                while (cursor.step()) {
                    if (cursor.isNull(0)) continue
                    val selected = decodeMessages(cursor.getText(0))?.getOrNull(cursor.getLong(1).toInt())
                    if (selected != null) yield(selected)
                }
            }
            conversationPreview(messages).replaceLoneSurrogates()
        }
    }

    private fun decodeMessages(json: String): List<UIMessage>? =
        runCatching { JsonInstant.decodeFromString<List<UIMessage>>(json) }.getOrNull()
            // 旧版本写入的落单代理字符可能吞掉了引号或反斜杠，还原后再试一次
            ?: runCatching { JsonInstant.decodeFromString<List<UIMessage>>(json.splitSqliteMergedSurrogates()) }
                .getOrNull()
}

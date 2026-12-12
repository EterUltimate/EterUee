package com.eterultimate.eteruee.data.db

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import com.eterultimate.eteruee.ai.ui.UIMessage
import com.eterultimate.eteruee.data.db.migrations.Migration_21_22
import com.eterultimate.eteruee.utils.JsonInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ConversationPreviewMigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
    )

    @Test
    fun upgradeKeepsSelectedBranchAndSurvivesMalformedLastNode() {
        val name = "preview-v21.db"
        helper.createDatabase(name, 21).apply {
            execSQL("INSERT INTO ConversationEntity (id, title, nodes, create_at, update_at) VALUES ('a', 'test', '[]', 1, 2)")
            execSQL("INSERT INTO ConversationEntity (id, title, nodes, create_at, update_at) VALUES ('b', 'empty', '[]', 1, 2)")
            val branch = listOf(UIMessage.user("not selected"), UIMessage.assistant("**current**"))
            execSQL(
                "INSERT INTO message_node (id, conversation_id, node_index, messages, select_index) VALUES ('n1', 'a', 0, ?, 1)",
                arrayOf(JsonInstant.encodeToString(branch)),
            )
            execSQL("INSERT INTO message_node (id, conversation_id, node_index, messages, select_index) VALUES ('n2', 'a', 1, '[', 0)")
            execSQL("INSERT INTO message_node (id, conversation_id, node_index, messages, select_index) VALUES ('n3', 'a', 2, zeroblob(2200000), 0)")
            close()
        }
        helper.runMigrationsAndValidate(name, 22, true, Migration_21_22).use { db ->
            db.query("SELECT preview FROM ConversationEntity ORDER BY id").use {
                assertTrue(it.moveToFirst())
                assertEquals("current", it.getString(0))
                assertTrue(it.moveToNext())
                assertEquals("", it.getString(0))
            }
            db.query("SELECT COUNT(*) FROM message_node").use {
                assertTrue(it.moveToFirst())
                assertEquals(3, it.getInt(0))
            }
        }
    }
}

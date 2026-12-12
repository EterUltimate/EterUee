package com.eterultimate.eteruee.data.db.dao

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.eterultimate.eteruee.data.db.AppDatabase
import com.eterultimate.eteruee.data.db.entity.ConversationEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GeneratedMetadataTest {
    @Test
    fun lateResponsesCannotOverwriteRenamesOrResurrectDeletedChats() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val dao = database.conversationDao()
            val row = ConversationEntity(
                id = "id", assistantId = "assistant", title = "", nodes = "[]", createAt = 0,
                updateAt = 3, chatSuggestions = "[]", isPinned = false,
            )
            dao.insert(row)
            assertEquals(1, dao.updateGeneratedTitle(row.id, "", "new"))
            assertEquals(0, dao.updateGeneratedTitle(row.id, "", "late"))
            assertEquals(0, dao.updateGeneratedSuggestions(row.id, 2, "[1]"))
            assertEquals(1, dao.updateGeneratedSuggestions(row.id, 3, "[2]"))
            assertEquals(row.copy(title = "new", chatSuggestions = "[2]"), dao.getConversationById(row.id))
            dao.deleteById(row.id)
            assertEquals(0, dao.updateGeneratedTitle(row.id, "new", "late"))
            assertEquals(0, dao.updateGeneratedSuggestions(row.id, 3, "[3]"))
            assertNull(dao.getConversationById(row.id))
        } finally {
            database.close()
        }
    }
}

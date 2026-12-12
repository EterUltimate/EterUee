package com.eterultimate.eteruee.di

import com.eterultimate.eteruee.data.files.ChatDraftStore
import com.eterultimate.eteruee.data.files.FilesManager
import com.eterultimate.eteruee.data.files.SkillManager
import com.eterultimate.eteruee.data.repository.ConversationRepository
import com.eterultimate.eteruee.data.repository.FavoriteRepository
import com.eterultimate.eteruee.data.repository.FolderRepository
import com.eterultimate.eteruee.data.repository.FilesRepository
import com.eterultimate.eteruee.data.repository.GenMediaRepository
import com.eterultimate.eteruee.data.repository.MemoryRepository
import com.eterultimate.eteruee.data.sync.importer.DeepSeekMigrator
import org.koin.dsl.module

val repositoryModule = module {
    single { DeepSeekMigrator(get(), get(), get(), get()) }
    single { ChatDraftStore(get(), get()) }
    single {
        ConversationRepository(get(), get(), get(), get(), get(), get(), get())
    }

    single {
        FolderRepository(get(), get())
    }

    single {
        MemoryRepository(get())
    }

    single {
        GenMediaRepository(get())
    }

    single {
        FilesRepository(get())
    }

    single {
        FavoriteRepository(get())
    }

    single {
        FilesManager(get(), get(), get(), get())
    }

    single {
        SkillManager(get(), get())
    }
}


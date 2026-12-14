/**
 * Exposes Room database and DAO singletons via Hilt for repositories, ViewModels, and workers.
 * Keeps database construction centralized in [PlannerDatabase.getInstance].
 */
package com.example.dailyplanner.core.di

import android.content.Context
import com.example.dailyplanner.core.data.local.OutboxDao
import com.example.dailyplanner.core.data.local.PlannerDao
import com.example.dailyplanner.core.data.local.PlannerDatabase
import com.example.dailyplanner.core.data.local.PlannerHistoryDao
import com.example.dailyplanner.core.data.local.ReminderDao
import com.example.dailyplanner.core.data.local.TemplateDao
import com.example.dailyplanner.feature.templates.data.TemplateRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Hilt DI module providing database and DAO bindings across the application graph.
 * Why: lets SyncWorker, ViewModels, and repositories share one Room database connection.
 * How: delegates each DAO getter to the singleton [PlannerDatabase] instance.
 */
@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): PlannerDatabase {
        return PlannerDatabase.getInstance(context)
    }

    @Provides
    fun provideTemplateDao(database: PlannerDatabase): TemplateDao {
        return database.templateDao()
    }

    @Provides
    fun providePlannerDao(database: PlannerDatabase): PlannerDao {
        return database.plannerDao()
    }

    @Provides
    fun provideReminderDao(database: PlannerDatabase): ReminderDao {
        return database.reminderDao()
    }

    @Provides
    fun provideOutboxDao(database: PlannerDatabase): OutboxDao {
        return database.outboxDao()
    }

    @Provides
    fun providePlannerHistoryDao(database: PlannerDatabase): PlannerHistoryDao {
        return database.plannerHistoryDao()
    }

    @Provides
    @Singleton
    fun provideTemplateRepository(templateDao: TemplateDao): TemplateRepository {
        return TemplateRepository(templateDao)
    }
}

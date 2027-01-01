package ps.mgtik.hotspot.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import ps.mgtik.hotspot.data.tethering.MgtikTetheringDatabase
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object TetheringModule {
    @Provides @Singleton
    fun tetheringDatabase(@ApplicationContext context: Context): MgtikTetheringDatabase = MgtikTetheringDatabase.create(context)
}

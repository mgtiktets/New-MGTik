package ps.mgtik.hotspot.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import ps.mgtik.hotspot.data.access.MgtikAccessDatabase
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AccessModule {
    @Provides @Singleton
    fun accessDatabase(@ApplicationContext context: Context): MgtikAccessDatabase = MgtikAccessDatabase.create(context)
}

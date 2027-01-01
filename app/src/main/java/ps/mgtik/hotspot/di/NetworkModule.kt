package ps.mgtik.hotspot.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import ps.mgtik.hotspot.data.network.MgtikNetworkDatabase
import javax.inject.Singleton

/** نسخة واحدة من قاعدة الشبكة يتشاركها المحرك ومركز قاعدة البيانات والسجلات الذكية. */
@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {
    @Provides @Singleton
    fun networkDatabase(@ApplicationContext context: Context): MgtikNetworkDatabase = MgtikNetworkDatabase.create(context)
}

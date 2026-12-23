package oolong.client.media

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import oolong.client.data.identity.getUserAgent
import oolong.core.network.TiebaProfile
import java.io.File

/** Videos seen before, kept on disk so opening one again or seeking back does not download it again. */
@OptIn(UnstableApi::class)
internal object VideoCache {
    private const val MaxBytes = 256L * 1024 * 1024

    @Volatile
    private var cache: SimpleCache? = null

    private fun cache(context: Context): SimpleCache = cache ?: synchronized(this) {
        cache ?: SimpleCache(
            File(context.cacheDir, "video"),
            LeastRecentlyUsedCacheEvictor(MaxBytes),
            StandaloneDatabaseProvider(context),
        ).also { cache = it }
    }

    /** How much of the videos is kept, not counting the cache's own records. */
    fun size(context: Context): Long = cache(context.applicationContext).cacheSpace

    /** Forgets every video kept; one playing reads on from the network. */
    fun clear(context: Context) {
        val cache = cache(context.applicationContext)
        cache.keys.toList().forEach { runCatching { cache.removeResource(it) } }
    }

    fun dataSource(context: Context): DataSource.Factory {
        val app = context.applicationContext
        // The video servers may refuse requests that do not come from the app
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(getUserAgent("tieba/${TiebaProfile.PROTO.version}"))
        return CacheDataSource.Factory()
            .setCache(cache(app))
            .setUpstreamDataSourceFactory(DefaultDataSource.Factory(app, http))
            .setCacheKeyFactory { spec -> spec.uri.buildUpon().clearQuery().build().toString() }
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }
}

package org.retrocs.retrohive

import android.app.Application
import android.os.Build
import android.util.Log
import androidx.work.Constraints
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.retrocs.retrohive.database.RetroHiveDatabase
import org.retrocs.retrohive.sync.SyncManager

/**
 * The application, which exists for one reason: telling Coil how to read a GIF.
 *
 * Coil decodes a still from an animated GIF unless a decoder is registered, so an
 * avatar that animates everywhere else would be a single frame here. The engine
 * goes to some trouble to keep animation - it counts the frames and resizes with
 * Imagick rather than flattening to the first - and a client that drops it is the
 * only thing in the chain undoing that work.
 *
 * Two decoders because the platform changed: `ImageDecoder` is the modern one and
 * needs API 28, and `GifDecoder` is the fallback for older devices. Coil picks
 * whichever is registered.
 */
class RetroHiveApp : Application(), ImageLoaderFactory {
    
    var syncManager: SyncManager? = null
        private set
    
    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .components {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    add(ImageDecoderDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
            }
            .build()

    override fun onCreate() {
        super.onCreate()
        
        // Firebase Crashlytics disabled - requires offline plugin dependency
        // Firebase.initialize(this)
        // Firebase.crashlytics.setCrashlyticsCollectionEnabled(true)
        // 
        // Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
        //     Firebase.crashlytics.recordException(throwable)
        //     Runtime.getRuntime().exit(0)
        // }
        
        CoroutineScope(Dispatchers.IO).launch {
            try {
                RetroHiveDatabase.getDatabase(this@RetroHiveApp)
                val instanceRoot = org.retrocs.retrohive.data.TokenStore.instanceRoot(applicationContext)
                if (!instanceRoot.isNullOrEmpty()) {
                    val db = RetroHiveDatabase.getDatabase(applicationContext)
                    val instanceId = instanceRoot.replace("https://", "").replace("http://", "")
                    val token = org.retrocs.retrohive.data.TokenStore(applicationContext).token(instanceId)
                    val apiClient = org.retrocs.retrohive.net.ApiClient(instanceRoot, token)
                    syncManager = SyncManager(applicationContext, apiClient, db.itemDao(), db.pendingWriteDao(), db.syncMetadataDao())
                    syncManager?.sync()
                } else {
                    Log.w("RetroHiveApp", "No instance URL configured, skipping initial sync")
                }
            } catch (e: Exception) {
                Log.e("RetroHiveApp", "Initial sync failed", e)
            }
        }
    }
}

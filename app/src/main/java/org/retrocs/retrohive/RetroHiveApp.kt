package org.retrocs.retrohive

import android.app.Application
import android.os.Build
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder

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
}

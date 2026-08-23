package org.retrocs.retrohive.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import org.retrocs.retrohive.data.ImageKind
import org.retrocs.retrohive.data.ItemImage

/**
 * One set of pictures, full screen, swipeable.
 *
 * The same shape as the iOS viewer and the web client's lightbox: a set is a
 * section, and paging stays inside it. The publisher's artwork and somebody's
 * photographs answer different questions, and swiping from the last box scan
 * into a picture of a shelf is not what the gesture should do.
 */
// `HorizontalPager` and `rememberPagerState` are ExperimentalFoundationApi in
// Compose 1.5 - they moved out of experimental later, and this project is not
// there yet. Warnings are errors here, so using them without saying so fails the
// build rather than printing a note.
//
// On the function rather than the file: an opt-in that covers a whole file
// quietly covers whatever is added to it next.
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ImageViewer(
    images: List<ItemImage>,
    startAt: Int,
    onClose: () -> Unit,
) {
    if (images.isEmpty()) {
        onClose()
        return
    }

    Dialog(
        onDismissRequest = onClose,
        // Wider than a dialog's default, and not dismissed by a stray tap on the
        // picture - somebody dragging a zoomed photograph would lose it.
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val pager = rememberPagerState(
            initialPage = startAt.coerceIn(0, images.lastIndex),
            pageCount = { images.size },
        )
        var scale by remember { mutableFloatStateOf(1f) }
        var offsetX by remember { mutableFloatStateOf(0f) }
        var offsetY by remember { mutableFloatStateOf(0f) }

        // Reset on every page.
        //
        // Arriving at the next photograph still zoomed into the corner the last
        // one was zoomed into shows a piece of something nobody chose.
        LaunchedEffect(pager.currentPage) {
            scale = 1f
            offsetX = 0f
            offsetY = 0f
        }

        Surface(color = Color.Black, modifier = Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize()) {
                HorizontalPager(
                    state = pager,
                    // Paging is off while zoomed in: a drag then means "move the
                    // picture", and both gestures would be fighting for it.
                    userScrollEnabled = scale <= 1f,
                    modifier = Modifier.fillMaxSize(),
                ) { page ->
                    val image = images[page]
                    // The largest the engine has. A display copy enlarged is a
                    // bigger blurry picture rather than more of the photograph.
                    val url = image.urls?.original ?: image.urls?.display ?: image.urls?.thumb
                    AsyncImage(
                        model = url,
                        contentDescription = image.caption,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(page) {
                                detectTransformGestures { _, pan, zoom, _ ->
                                    scale = (scale * zoom).coerceIn(1f, 8f)
                                    if (scale <= 1f) {
                                        offsetX = 0f
                                        offsetY = 0f
                                    } else {
                                        offsetX += pan.x
                                        offsetY += pan.y
                                    }
                                }
                            }
                            .pointerInput(page) {
                                detectTapGestures(onDoubleTap = {
                                    // Closer, or back to whole - faster than
                                    // pinching for either.
                                    if (scale > 1f) {
                                        scale = 1f; offsetX = 0f; offsetY = 0f
                                    } else {
                                        scale = 3f
                                    }
                                })
                            }
                            .graphicsLayer(
                                scaleX = scale,
                                scaleY = scale,
                                translationX = offsetX,
                                translationY = offsetY,
                            ),
                    )
                }

                IconButton(
                    onClick = onClose,
                    modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "Close", tint = Color.White)
                }

                if (images.size > 1) {
                    Text(
                        "${pager.currentPage + 1} of ${images.size}",
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.align(Alignment.TopEnd).padding(16.dp),
                    )
                }

                val caption = viewerCaption(images.getOrNull(pager.currentPage))
                if (caption != null) {
                    Text(
                        caption,
                        color = Color.White,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(Color(0x99000000))
                            .padding(12.dp),
                    )
                }
            }
        }
    }
}

/**
 * What a picture is, in words.
 *
 * `ItemImage` carries the raw slug and the app turns it into words - the same
 * thing the photo screen does, and the same thing the iOS viewer had to be
 * corrected to do after reading a label off the wrong type.
 */
private fun viewerCaption(image: ItemImage?): String? {
    if (image == null) return null
    val words = listOfNotNull(
        image.kind?.let { ImageKind.from(it).label },
        image.caption?.takeIf { it.isNotBlank() },
    )
    return words.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

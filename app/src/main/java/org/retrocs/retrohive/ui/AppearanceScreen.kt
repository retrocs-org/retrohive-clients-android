package org.retrocs.retrohive.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import org.retrocs.retrohive.R
import org.retrocs.retrohive.data.Session

/**
 * How this copy of the app looks: the theme, and the icon on the launcher.
 *
 * One page rather than two menu entries, because both answer the same question
 * and neither is big enough to be a screen of its own.
 *
 * The themes are shown as cards rather than a list of names. A theme is a thing
 * somebody chooses by looking, and a row of words asks them to remember what
 * Macchiato was like - so each card is painted in its own colours.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppearanceScreen(session: Session, onDone: () -> Unit, onChosen: () -> Unit) {
    var chosenFlavour by remember { mutableStateOf(Flavour.from(session.flavourSlug)) }
    val context = LocalContext.current
    var chosenIcon by remember { mutableStateOf(AppIcon.current(context)) }

    val previews = mapOf(
        AppIcon.VIVID to R.mipmap.ic_launcher,
        AppIcon.LIGHT to R.mipmap.ic_launcher_light,
        AppIcon.DEEP to R.mipmap.ic_launcher_deep,
        AppIcon.CANDY to R.mipmap.ic_launcher_candy,
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Appearance") },
                navigationIcon = { TextButton(onClick = onDone) { Text("Done") } },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(20.dp)
        ) {
            Flavour.entries.map { it.family }.distinct().forEach { family ->
                Text(family, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(10.dp))
                // Two at a time, which is what fits a phone at a size where the
                // accent bar still reads as a colour rather than a line.
                Flavour.entries.filter { it.family == family }.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        pair.forEach { flavour ->
                            Box(Modifier.weight(1f)) {
                                ThemeCard(flavour, flavour == chosenFlavour) {
                                    session.chooseFlavour(flavour.slug)
                                    chosenFlavour = flavour
                                    onChosen()
                                }
                            }
                        }
                        // A row of one would stretch its card across the width
                        // and make the last theme look like a different kind of
                        // thing.
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(12.dp))
                }
                Spacer(Modifier.height(14.dp))
            }

            Text("App icon", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                AppIcon.entries.forEach { icon ->
                    Column(
                        Modifier.clickable {
                            AppIcon.choose(context, icon)
                            chosenIcon = icon
                        },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Image(
                            painter = painterResource(previews[icon] ?: R.mipmap.ic_launcher),
                            contentDescription = icon.label,
                            modifier = Modifier.size(58.dp)
                                .clip(RoundedCornerShape(13.dp))
                                .border(
                                    if (icon == chosenIcon) 3.dp else 0.dp,
                                    if (icon == chosenIcon) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.surface,
                                    RoundedCornerShape(13.dp),
                                ),
                        )
                        Spacer(Modifier.height(5.dp))
                        Text(
                            icon.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (icon == chosenIcon) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
            Text(
                "Both are kept on this device. Another phone signed in to the same " +
                    "account can look different.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

/**
 * A theme, painted in its own colours.
 *
 * The top half is the page as that theme draws it - two lines of text and the
 * accent - and the bottom is the name on the theme's own surface. Somebody can
 * tell Frappé from Mocha by looking, which a name and a dot cannot do.
 */
@Composable
private fun ThemeCard(flavour: Flavour, chosen: Boolean, onClick: () -> Unit) {
    val p = flavour.palette
    Column(
        Modifier.clip(RoundedCornerShape(12.dp))
            .border(
                if (chosen) 3.dp else 0.dp,
                // Ringed in its own accent, so the mark reads as part of the
                // theme rather than as the app's opinion of it.
                if (chosen) p.accent else p.base,
                RoundedCornerShape(12.dp),
            )
            .clickable { onClick() },
    ) {
        Column(Modifier.fillMaxWidth().background(p.base).padding(12.dp)) {
            // Text as bars rather than words: a card is a picture of a theme,
            // and lorem ipsum in six languages is a translation problem for
            // something nobody reads.
            Box(Modifier.size(width = 78.dp, height = 7.dp)
                .clip(RoundedCornerShape(3.dp)).background(p.text))
            Spacer(Modifier.height(7.dp))
            Box(Modifier.size(width = 50.dp, height = 7.dp)
                .clip(RoundedCornerShape(3.dp)).background(p.dim))
            Spacer(Modifier.height(11.dp))
            Box(Modifier.fillMaxWidth().height(11.dp)
                .clip(RoundedCornerShape(5.dp)).background(p.accent))
        }
        Column(Modifier.fillMaxWidth().background(p.surface)
            .padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(flavour.label, style = MaterialTheme.typography.titleSmall, color = p.text)
            Text(flavour.note, style = MaterialTheme.typography.labelSmall, color = p.dim)
        }
    }
}

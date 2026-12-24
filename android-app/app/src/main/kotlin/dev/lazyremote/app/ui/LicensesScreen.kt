package dev.lazyremote.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lazyremote.app.R
import dev.lazyremote.client.ThirdPartyComponent
import dev.lazyremote.client.paragraphs
import dev.lazyremote.client.parseLicenses

/** The components shipped in the app and their licenses, read from the file the notice generator writes. */
@Composable
internal fun LicensesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val notices = remember {
        val file = context.resources.openRawResource(R.raw.third_party_licenses)
        parseLicenses(file.bufferedReader().use { it.readText() })
    }
    val texts = remember(notices) { notices.texts.map { it.title to paragraphs(it.text) } }
    val separator = stringResource(R.string.licenses_separator)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val body = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp)

    Column(Modifier.fillMaxSize()) {
        BackTopBar(stringResource(R.string.settings_licenses), onBack, inset = 4.dp)
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(start = 20.dp, top = 8.dp, end = 20.dp, bottom = 24.dp),
        ) {
            item {
                val style = MaterialTheme.typography.bodyMedium
                Text(stringResource(R.string.licenses_intro), style = style, color = muted)
            }
            items(notices.components) { component -> Component(component, separator) }
            texts.forEach { (title, paragraphs) ->
                item {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(top = 16.dp, bottom = 6.dp).semantics { heading() },
                    )
                }
                items(paragraphs) { paragraph ->
                    Text(paragraph, style = body, color = muted, modifier = Modifier.padding(bottom = 18.dp))
                }
            }
        }
    }
}

@Composable
private fun Component(component: ThirdPartyComponent, separator: String) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val body = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp)
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(top = 16.dp)) {
        Text(component.name, style = MaterialTheme.typography.bodyMedium)
        Text(
            text = component.version + ", " + component.licenses.joinToString(separator),
            style = body,
            color = muted,
            modifier = Modifier.padding(top = 2.dp),
        )
        component.termsUrl?.let { url -> Text(url.removePrefix("https://"), style = body, color = muted) }
    }
}

package tech.robben.csmobile.ui.manage

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import tech.robben.csmobile.R

/** Entry point for the admin views that don't fit the three main tabs. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManageScreen(onOpenAllowlists: () -> Unit, onOpenComponents: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text(stringResource(R.string.manage_title)) })
        Entry(
            icon = Icons.AutoMirrored.Filled.List,
            title = stringResource(R.string.manage_allowlists),
            description = stringResource(R.string.manage_allowlists_desc),
            onClick = onOpenAllowlists,
        )
        HorizontalDivider()
        Entry(
            icon = Icons.Filled.Info,
            title = stringResource(R.string.manage_components),
            description = stringResource(R.string.manage_components_desc),
            onClick = onOpenComponents,
        )
        HorizontalDivider()
    }
}

@Composable
private fun Entry(icon: ImageVector, title: String, description: String, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(description) },
        leadingContent = { Icon(icon, contentDescription = null) },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

package com.pilerks1.tenbitrec.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.exclude
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.pilerks1.tenbitrec.R
import com.pilerks1.tenbitrec.ui.style.HeadingDimensions

/**
 * Full-screen page with the app's one heading style: a Material 3 small top app bar that stays pinned while
 * [content] scrolls, with a back button left of the title. [content] must apply the padding it receives and start
 * [HeadingDimensions.contentGap] below it, inside its scrolling area.
 */
@Composable
internal fun TitledScreen(
    title: String,
    onNavigateUp: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable (PaddingValues) -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    HeadingIconButton(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.ui_back), onNavigateUp)
                },
                actions = actions,
                expandedHeight = HeadingDimensions.height,
                windowInsets = TopAppBarDefaults.windowInsets.exclude(WindowInsets(top = HeadingDimensions.cutoutOverlap))
            )
        },
        content = content
    )
}

/** Icon button for the heading's back button and [TitledScreen] actions. */
@Composable
internal fun HeadingIconButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    IconButton(onClick = onClick) { Icon(icon, contentDescription = description) }
}

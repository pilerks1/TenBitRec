package com.pilerks1.tenbitrec.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.pilerks1.tenbitrec.ui.style.HeadingDimensions
import kotlinx.coroutines.launch

/**
 * Pages to swipe between, with a tab above for each, for [TitledScreen] content. A single tab isn't shown.
 */
@Composable
internal fun TabbedPages(
    pagerState: PagerState,
    tabs: List<String>,
    modifier: Modifier = Modifier,
    page: @Composable (Int) -> Unit
) {
    val scope = rememberCoroutineScope()
    val selectedTab = pagerState.targetPage
    Column(modifier.fillMaxSize()) {
        if (tabs.size > 1) PrimaryTabRow(selectedTabIndex = selectedTab) {
            tabs.forEachIndexed { index, title ->
                Tab(
                    selected = index == selectedTab,
                    onClick = { scope.launch { pagerState.animateScrollToPage(index) } },
                    modifier = Modifier.height(HeadingDimensions.tabHeight),
                    text = { Text(title, softWrap = false) }
                )
            }
        }
        HorizontalPager(pagerState, Modifier.weight(1f), verticalAlignment = Alignment.Top) { page(it) }
    }
}

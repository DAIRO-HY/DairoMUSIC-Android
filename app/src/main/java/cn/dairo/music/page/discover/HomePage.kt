package cn.dairo.music.page.discover

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.media3.common.util.UnstableApi
import cn.dairo.music.page.favorite.FavoritePage
import cn.dairo.music.store.DiscoverStore

/**
 * 首页:发现页有内容时显示发现页,没有内容时显示音乐页
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun HomePage() {

    /** 打开之后只会从发现页变成音乐页,避免正在看音乐页时突然切换 */
    var isDiscover by remember { mutableStateOf(DiscoverStore.isVisible) }
    LaunchedEffect(DiscoverStore.isVisible) {
        if (!DiscoverStore.isVisible) {
            isDiscover = false
        }
    }
    if (isDiscover) {
        DiscoverPage()
    } else {
        FavoritePage()
    }
}

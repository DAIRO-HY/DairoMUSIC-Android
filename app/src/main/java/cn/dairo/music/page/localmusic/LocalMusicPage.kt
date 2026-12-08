package cn.dairo.music.page.localmusic

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import cn.dairo.music.api.model.MusicModel
import cn.dairo.music.components.ActionSheet
import cn.dairo.music.components.AlertButton
import cn.dairo.music.components.AppAlert
import cn.dairo.music.components.AppRoot
import cn.dairo.music.components.ButtonRole
import cn.dairo.music.components.MiniPlayerBar
import cn.dairo.music.components.MusicItemView
import cn.dairo.music.components.NavigationPage
import cn.dairo.music.components.SwipeActionRow
import cn.dairo.music.constants.FavoriteId
import cn.dairo.music.extension.listBackground
import cn.dairo.music.extension.nameText
import cn.dairo.music.extension.secondaryText
import cn.dairo.music.page.musicinfo.MusicInfoSheet
import cn.dairo.music.player.PlayerManager
import cn.dairo.music.store.FavoriteStore
import cn.dairo.music.store.LocalMusicStore
import cn.dairo.music.store.SettingStore
import cn.dairo.music.util.LocalSyncUtil
import cn.dairo.music.util.rememberStateObject
import cn.dairo.ui.root.Toast

/**
 * 本地音乐,用系统文件选择器导入歌曲,没有登录时也可以播放
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun LocalMusicPage() {
    val vm = rememberStateObject { LocalMusicViewModel() }

    /** 显示全部添加到歌单的选择 */
    var showFavoritePicker by remember { mutableStateOf(false) }

    /** 要显示详情的歌曲 */
    var infoMusic by remember { mutableStateOf<MusicModel?>(null) }

    /** 要删除的歌曲 */
    var deleteMusic by remember { mutableStateOf<MusicModel?>(null) }

    /** 系统的文件选择器,不需要存储权限 */
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.importFiles(it) }
    val background = Color.listBackground
    NavigationPage(
        title = "本地音乐",
        actions = {
            if (SettingStore.isLogin && vm.musicList.isNotEmpty()) {
                IconButton(onClick = { showFavoritePicker = true }) {
                    Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = "全部添加到歌单")
                }
            }
            IconButton(
                enabled = !vm.isImporting,
                onClick = {
                    runCatching { picker.launch(arrayOf("audio/*")) }.onFailure { Toast.show("没有找到系统的文件选择器") }
                },
            ) {
                Icon(Icons.Default.Add, contentDescription = "导入歌曲")
            }
        },
    ) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(Modifier.fillMaxSize()) {
                if (vm.musicList.isEmpty()) {
                    item {
                        Text(
                            "点击右上角的+,选择手机里的歌曲\n支持mp3、m4a、aac、wav、flac",
                            color = Color.secondaryText,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 40.dp),
                        )
                    }
                }
                itemsIndexed(vm.musicList, key = { _, music -> music.id }) { i, music ->
                    SwipeActionRow(backgroundColor = background, onAction = { deleteMusic = music }) {
                        MusicItemView(
                            music,
                            isPlaying = PlayerManager.favoriteId == FavoriteId.LOCAL && PlayerManager.music?.id == music.id,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    PlayerManager.prepareAndPlay(vm.musicList, i, FavoriteId.LOCAL)

                                    //点击歌曲之后打开播放页面
                                    AppRoot.showPlaying()
                                }
                                .padding(horizontal = 16.dp),
                        ) {
                            infoMusic = music
                        }
                    }
                    HorizontalDivider(Modifier.padding(start = 74.dp))
                }
            }
            if (vm.isImporting) {
                CircularProgressIndicator(Modifier.align(Alignment.Center))
            }
        }
        MiniPlayerBar(Modifier.navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 4.dp))
    }
    infoMusic?.let {
        MusicInfoSheet(it, favoriteId = null) { infoMusic = null }
    }
    ActionSheet(
        isPresented = showFavoritePicker,
        title = "全部添加到歌单",
        onDismiss = { showFavoritePicker = false },
        buttons = FavoriteStore.list.map { favorite ->
            AlertButton(favorite.name) {
                LocalSyncUtil.add(vm.musicList, favorite.id) {
                    Toast.show("已添加到「${favorite.name}」")
                }
            }
        } + AlertButton("取消", ButtonRole.CANCEL),
    )

    //点击按钮时弹框先关闭(变量变成null)再执行操作,要先保存下来
    val deletingMusic = deleteMusic
    AppAlert(
        isPresented = deleteMusic != null,
        title = "确定删除「${deleteMusic?.nameText ?: ""}」吗？",
        message = "会删除App里保存的文件,已经同步到服务器的不受影响",
        onDismiss = { deleteMusic = null },
        buttons = listOf(
            AlertButton("删除", ButtonRole.DESTRUCTIVE) {
                deletingMusic?.let { vm.delete(it) }
            },
            AlertButton("取消", ButtonRole.CANCEL),
        ),
    )
}

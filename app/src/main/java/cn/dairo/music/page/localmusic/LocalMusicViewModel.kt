package cn.dairo.music.page.localmusic

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cn.dairo.music.api.model.MusicModel
import cn.dairo.music.constants.EventName
import cn.dairo.music.store.LocalMusicStore
import cn.dairo.music.util.LocalSyncUtil
import cn.dairo.music.util.NotificationCenter
import cn.dairo.music.util.ObservableObject
import cn.dairo.ui.root.Toast
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

class LocalMusicViewModel : ObservableObject() {

    companion object {

        /** 导入用的协程,离开页面之后继续导入 */
        private val importScope = MainScope()

        /** 是否正在导入,重新打开页面时也能看到 */
        private var importing by mutableStateOf(false)
    }

    /** 本地歌曲 */
    var musicList by mutableStateOf(LocalMusicStore.list)

    /** 是否正在导入 */
    val isImporting: Boolean
        get() = importing

    init {
        NotificationCenter.observe(this.scope, EventName.MUSIC_CHANGE) {
            this.musicList = LocalMusicStore.list
        }
    }

    /** 导入选择的文件 */
    fun importFiles(uris: List<Uri>) {
        if (uris.isEmpty() || importing) {
            return
        }
        importing = true
        importScope.launch {
            val failCount = LocalMusicStore.importFiles(uris)
            importing = false
            Toast.show(if (failCount == 0) "导入成功" else "${failCount}个文件不能导入,可能是格式不支持或者文件损坏")
        }
    }

    /** 删除本地歌曲 */
    fun delete(music: MusicModel) {
        LocalMusicStore.delete(music)
        LocalSyncUtil.start()
    }
}

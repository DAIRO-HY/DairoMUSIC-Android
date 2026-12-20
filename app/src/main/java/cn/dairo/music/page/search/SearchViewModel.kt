package cn.dairo.music.page.search

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.util.UnstableApi
import cn.dairo.music.api.MusicApi
import cn.dairo.music.api.http.ApiHttpBase
import cn.dairo.music.api.model.MusicModel
import cn.dairo.music.constants.FavoriteId
import cn.dairo.music.player.PlayerManager
import cn.dairo.music.store.SettingStore
import cn.dairo.music.util.ObservableObject
import cn.dairo.ui.root.Toast
import cn.dairo.ui.util.LocalObjectUtil

@UnstableApi
class SearchViewModel : ObservableObject() {

    companion object {

        /** 搜索历史的本地缓存名 */
        private const val KEY_HISTORY = "search_history"

        /** 最多保存的搜索历史数 */
        private const val MAX_HISTORY_COUNT = 20
    }

    /** 搜索关键词 */
    var key by mutableStateOf("")

    /** 搜索结果,服务器把曲库和采集平台(id为0)的结果混合在一起返回 */
    var musicList by mutableStateOf(emptyList<MusicModel>())

    /** 是否正在搜索,服务器要等采集平台搜索完成才返回,最多10秒左右 */
    var isSearching by mutableStateOf(false)

    /** 是否已经拿到搜索结果,拿到空列表时才显示"没有找到" */
    var isLoaded by mutableStateOf(false)

    /** 是否已经搜索过,没有搜索时显示搜索历史 */
    var isSearched by mutableStateOf(false)

    /** 搜索历史 */
    var history by mutableStateOf(emptyList<String>())

    /** 上一次的请求,重新搜索时取消,取消之后晚返回的结果不会回调 */
    private var request: ApiHttpBase? = null

    init {
        this.history = SettingStore.accountObjectName(KEY_HISTORY)?.let { LocalObjectUtil.read<List<String>>(it) } ?: emptyList()
    }

    /** 搜索,不显示遮罩层,等待期间可以返回、修改关键词重新搜索 */
    fun search() {
        val key = this.key.trim()
        if (key.isEmpty()) {
            return
        }
        this.addHistory(key)
        this.request?.cancel()
        this.isSearched = true
        this.musicList = emptyList()
        this.isLoaded = false
        this.isSearching = true
        this.request = MusicApi.search(key).hide().fail {
            Toast.show(it.msg ?: "搜索失败")
        }.error {
            Toast.show(it)
        }.finish {
            this.isSearching = false
        }.send {
            this.musicList = it
            this.isLoaded = true
        }
    }

    /** 点击搜索历史 */
    fun onHistoryClick(key: String) {
        this.key = key
        this.search()
    }

    /** 关键词清空时回到搜索历史 */
    fun onKeyChange(key: String) {
        this.key = key
        if (key.isEmpty()) {
            this.request?.cancel()
            this.request = null
            this.isSearching = false
            this.isSearched = false
        }
    }

    /** 播放搜索结果 */
    fun play(list: List<MusicModel>, index: Int) {
        PlayerManager.prepareAndPlay(list, index, FavoriteId.SEARCH)
    }

    /** 添加到搜索历史 */
    private fun addHistory(key: String) {
        this.history = (listOf(key) + this.history.filter { it != key }).take(MAX_HISTORY_COUNT)
        this.saveHistory()
    }

    /** 清空搜索历史 */
    fun onClearHistoryClick() {
        this.history = emptyList()
        this.saveHistory()
    }

    private fun saveHistory() {
        SettingStore.accountObjectName(KEY_HISTORY)?.let { LocalObjectUtil.write(this.history, it) }
    }

    override fun onCleared() {
        this.request?.cancel()
        super.onCleared()
    }
}

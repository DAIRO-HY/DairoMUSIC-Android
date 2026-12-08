package cn.dairo.music.store

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cn.dairo.music.api.HomeApi
import cn.dairo.music.api.model.SwiperModel
import cn.dairo.music.api.model.UsefulModel
import cn.dairo.ui.util.LocalObjectUtil

/**
 * 发现页的内容,没有轮播和推荐歌单时隐藏发现页
 * 属性都是Compose的状态,页面读取之后,变化时自动刷新
 */
object DiscoverStore {

    /** 轮播的本地缓存名 */
    private const val KEY_SWIPER = "discover_swiper"

    /** 推荐歌单的本地缓存名 */
    private const val KEY_USEFUL = "discover_useful"

    /** 轮播,还没有从服务器获取过时为null */
    var swiperList by mutableStateOf<List<SwiperModel>?>(null)
        private set

    /** 推荐歌单分组,还没有从服务器获取过时为null */
    var usefulList by mutableStateOf<List<UsefulModel>?>(null)
        private set

    init {
        this.restore()
    }

    /** 是否显示发现页,还没有获取到内容时先显示 */
    val isVisible: Boolean
        get() {
            val swiperList = this.swiperList ?: return true
            val usefulList = this.usefulList ?: return true
            return swiperList.isNotEmpty() || usefulList.any { it.favorites.isNotEmpty() }
        }

    /** 读取当前账号的本地缓存,切换账号之后也调用 */
    fun restore() {
        this.swiperList = SettingStore.accountObjectName(KEY_SWIPER)?.let { LocalObjectUtil.read<List<SwiperModel>>(it) }
        this.usefulList = SettingStore.accountObjectName(KEY_USEFUL)?.let { LocalObjectUtil.read<List<UsefulModel>>(it) }
    }

    /** 从服务器加载,过程中切换了账号时丢弃结果 */
    fun load(finish: () -> Unit = {}) {
        val swiperName = SettingStore.accountObjectName(KEY_SWIPER)
        val usefulName = SettingStore.accountObjectName(KEY_USEFUL)
        if (swiperName == null || usefulName == null) {
            finish()
            return
        }
        HomeApi.swiper().hide().send {
            LocalObjectUtil.write(it, swiperName)
            if (SettingStore.accountObjectName(KEY_SWIPER) == swiperName) {
                this.swiperList = it
            }
        }
        HomeApi.useful().hide().finish(finish).send {
            LocalObjectUtil.write(it, usefulName)
            if (SettingStore.accountObjectName(KEY_USEFUL) == usefulName) {
                this.usefulList = it
            }
        }
    }
}

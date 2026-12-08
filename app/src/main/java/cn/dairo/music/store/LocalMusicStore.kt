package cn.dairo.music.store

import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import cn.dairo.music.api.model.MusicModel
import cn.dairo.music.constants.EventName
import cn.dairo.music.util.NotificationCenter
import cn.dairo.ui.DairoUI
import cn.dairo.ui.util.LocalObjectUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import java.util.UUID

/** 添加到歌单的本地歌曲的同步状态 */
@Serializable
enum class LocalFavoriteState {

    /** 只保存在本机 */
    LOCAL,

    /** 等待上传、上传中 */
    UPLOADING,

    /** 上传失败 */
    FAILED,
}

/**
 * 添加到歌单的本地歌曲,同步到服务器之后删除这条记录,改为显示服务器上的歌曲
 */
@Serializable
data class LocalFavoriteModel(

    /** 本地歌曲ID */
    val localId: Long,

    /** 所在的歌单ID */
    val favoriteId: Long,

    /** 同步状态 */
    val state: LocalFavoriteState,

    /** 上传之后是否公开 */
    val isPublic: Boolean,

    /** 已经上传得到的歌曲ID,添加到歌单失败时重试不用再上传 */
    val musicId: Long? = null,

    /** 已经上传的歌曲在服务器上是否公开 */
    val uploadedPublic: Boolean? = null,

    /** 上传过程中从歌单移除了,页面不再显示,服务器上的歌曲删除之后再删除这条记录 */
    val isRemoved: Boolean = false,

    /** 记录的唯一标识,移除之后重新添加的是另一条记录 */
    val key: String = UUID.randomUUID().toString(),
)

/**
 * 本地音乐:用系统文件选择器导入的歌曲复制到App里保存,所有账号共用
 * 本地歌曲的ID是负数,和服务器的歌曲(正数)、采集平台的歌曲(0)区分
 * 添加到歌单的记录按账号保存
 * 只在主线程修改
 */
object LocalMusicStore {

    /** 本地歌曲列表的文件名 */
    private const val KEY_LIST = "local_music"

    /** 添加到歌单的本地歌曲的文件名 */
    const val KEY_FAVORITE = "local_favorite"

    /** 封面地址的前缀,后面是文件名 */
    private const val LOGO_PREFIX = "local-music://"

    /** 可以导入的格式,都是播放器能播放、服务器能接收的 */
    private val ALLOW_EXTS = setOf("mp3", "m4a", "aac", "wav", "flac")

    /** 内存里的本地歌曲 */
    private var mList: List<MusicModel>? = null

    /** 内存里的歌单记录,key是账号的缓存名 */
    private val mFavorites = HashMap<String, List<LocalFavoriteModel>>()

    /** 记录变化的次数,页面读取之后,记录变化时自动刷新 */
    private var version by mutableIntStateOf(0)

    /** 上传进度(百分比),key是本地歌曲ID */
    private val progressMap = mutableStateMapOf<Long, Int>()

    /** 保存歌曲文件的目录 */
    private val folder: File
        get() = File(DairoUI.context.filesDir, "local_music").also { it.mkdirs() }

    /** 本地歌曲,最近导入的在前面 */
    var list: List<MusicModel>
        get() {
            mList?.let { return it }
            val list = LocalObjectUtil.read<List<MusicModel>>(KEY_LIST) ?: emptyList()
            mList = list
            return list
        }
        private set(value) {
            mList = value
            LocalObjectUtil.write(value, KEY_LIST)
            postChange()
        }

    /** 歌曲文件,文件不存在时返回null */
    fun file(music: MusicModel): File? {
        val name = music.localFile ?: return null
        return File(folder, name).takeIf { it.isFile }
    }

    /** 本地封面的文件,不是本地封面时返回null */
    fun logoFile(logo: String): File? {
        if (!logo.startsWith(LOGO_PREFIX)) {
            return null
        }
        return File(folder, logo.removePrefix(LOGO_PREFIX))
    }

    /**
     * 导入歌曲文件,复制到App里并读取歌名、歌手、专辑、封面
     * @return 没有导入成功的文件数
     */
    suspend fun importFiles(uris: List<Uri>): Int {
        var failCount = 0
        for (uri in uris) {
            val id = this.newId()
            val music = withContext(Dispatchers.IO) { importFile(uri, id) }
            if (music == null) {
                failCount += 1
            } else {
                this.list = listOf(music) + this.list
            }
        }
        return failCount
    }

    /** 新的本地歌曲ID,用时间生成,删除之后也不会重复使用 */
    private fun newId(): Long {
        return minOf(-System.currentTimeMillis(), (this.list.minOfOrNull { it.id } ?: 0) - 1)
    }

    /** 导入一个文件,失败时返回null,在后台线程 */
    private fun importFile(uri: Uri, id: Long): MusicModel? {
        val resolver = DairoUI.context.contentResolver
        val fileName = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull() ?: ""
        var ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext !in ALLOW_EXTS) {

            //文件名没有扩展名时,用文件类型判断
            ext = runCatching { resolver.getType(uri) }.getOrNull()?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) } ?: ""
        }
        if (ext !in ALLOW_EXTS) {
            return null
        }
        val name = "${-id}"
        val target = File(folder, "$name.$ext")
        val logoFile = File(folder, "$name.logo")
        val retriever = MediaMetadataRetriever()
        try {
            val input = resolver.openInputStream(uri) ?: return null
            input.use { source ->
                target.outputStream().use { source.copyTo(it) }
            }

            //不能播放的(损坏的)会抛出异常或者没有声音,不导入
            retriever.setDataSource(target.absolutePath)
            if (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == null) {
                target.delete()
                return null
            }
            val text = { key: Int -> retriever.extractMetadata(key)?.trim()?.takeIf { it.isNotEmpty() } }
            val picture = retriever.embeddedPicture
            if (picture != null) {
                logoFile.writeBytes(picture)
            }
            return MusicModel(
                id = id,
                name = text(MediaMetadataRetriever.METADATA_KEY_TITLE) ?: fileName.substringBeforeLast('.').ifEmpty { null },
                artist = text(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                album = text(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                logo = if (picture != null) LOGO_PREFIX + logoFile.name else null,
                duration = text(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull(),
                localFile = target.name,
            )
        } catch (e: Exception) {
            target.delete()
            logoFile.delete()
            return null
        } finally {
            runCatching { retriever.release() }
        }
    }

    /** 删除本地歌曲和文件,已经同步到服务器的不受影响 */
    fun delete(music: MusicModel) {
        this.removeFavorites { it.localId == music.id }
        this.file(music)?.delete()
        music.logo?.let { this.logoFile(it) }?.delete()
        this.list = this.list.filter { it.id != music.id }
    }

    /*----------------------------------------------------------------------------------*/

    /** 当前账号添加到歌单的本地歌曲,不包括已经移除的 */
    val favorites: List<LocalFavoriteModel>
        get() = SettingStore.accountObjectName(KEY_FAVORITE)?.let { name -> favorites(name).filter { !it.isRemoved } } ?: emptyList()

    /**
     * 读取指定账号的记录,上传过程中可能切换了账号
     * @param name 账号的缓存名
     */
    fun favorites(name: String): List<LocalFavoriteModel> {
        return mFavorites.getOrPut(name) { LocalObjectUtil.read<List<LocalFavoriteModel>>(name) ?: emptyList() }
    }

    /** 保存指定账号的记录 */
    fun saveFavorites(list: List<LocalFavoriteModel>, name: String) {
        mFavorites[name] = list
        LocalObjectUtil.write(list, name)
        postChange()
    }

    /** 从歌单移除,正在上传或者已经上传的还要删除服务器上的歌曲,由LocalSyncUtil处理 */
    fun removeFavorites(filter: (item: LocalFavoriteModel) -> Boolean) {
        val name = SettingStore.accountObjectName(KEY_FAVORITE) ?: return
        val list = this.favorites(name).mapNotNull {
            if (!filter(it)) {
                it
            } else if (it.state == LocalFavoriteState.UPLOADING || it.musicId != null) {
                it.copy(isRemoved = true)
            } else {
                null
            }
        }
        this.saveFavorites(list, name)
    }

    /** 歌单里的本地歌曲 */
    fun musics(favoriteId: Long): List<MusicModel> {
        val items = this.favorites.filter { it.favoriteId == favoriteId }
        if (items.isEmpty()) {
            return emptyList()
        }
        val map = this.list.associateBy { it.id }
        return items.mapNotNull { map[it.localId]?.copy(favoriteId = favoriteId) }
    }

    /** 歌单里的记录 */
    fun favorite(localId: Long, favoriteId: Long): LocalFavoriteModel? {
        return this.favorites.firstOrNull { it.localId == localId && it.favoriteId == favoriteId }
    }

    /** 列表里显示的状态 */
    fun stateText(music: MusicModel): String {

        //读取之后,记录变化时页面自动刷新
        @Suppress("UNUSED_EXPRESSION")
        version
        val item = music.favoriteId?.let { this.favorite(music.id, it) } ?: return "本机"
        return when (item.state) {
            LocalFavoriteState.LOCAL -> "本机"
            LocalFavoriteState.UPLOADING -> progressMap[music.id]?.let { "上传中$it%" } ?: "等待上传"
            LocalFavoriteState.FAILED -> "上传失败"
        }
    }

    /** 更新上传进度,null表示没有在上传 */
    fun setProgress(localId: Long, value: Int?) {
        if (value == null) {
            progressMap.remove(localId)
        } else {
            progressMap[localId] = value
        }
    }

    private fun postChange() {
        version += 1
        NotificationCenter.post(EventName.MUSIC_CHANGE)
    }
}

package cn.dairo.music.util

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cn.dairo.music.api.ApiConst
import cn.dairo.music.api.model.MusicModel
import cn.dairo.music.extension.nameText
import cn.dairo.music.store.FavoriteStore
import cn.dairo.music.store.LocalFavoriteModel
import cn.dairo.music.store.LocalFavoriteState
import cn.dairo.music.store.LocalMusicStore
import cn.dairo.music.store.MusicStore
import cn.dairo.music.store.SettingStore
import cn.dairo.ui.root.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * 本地歌曲添加到歌单时的同步方式
 */
enum class LocalSyncMode(val value: Int, val label: String) {

    /** 每次询问 */
    ASK(0, "每次询问"),

    /** 只保存在本机 */
    LOCAL_ONLY(1, "只保存在本机"),

    /** 同步到服务器,仅自己可见 */
    UPLOAD_PRIVATE(2, "同步,仅自己可见"),

    /** 同步到服务器并公开 */
    UPLOAD_PUBLIC(3, "同步并公开");

    companion object {

        fun of(value: Int): LocalSyncMode = entries.firstOrNull { it.value == value } ?: ASK
    }
}

/**
 * 询问是否同步的弹框
 * @param musics 要添加的歌曲
 * @param canLocalOnly 是否可以选择只保存在本机
 * @param onSelect 选择之后的回调,取消时不回调
 */
class LocalSyncRequest(val musics: List<MusicModel>, val canLocalOnly: Boolean, val onSelect: (mode: LocalSyncMode) -> Unit)

/**
 * 本地歌曲添加到歌单、同步到服务器,只在主线程调用
 */
object LocalSyncUtil {

    /** 服务器能接收的最大文件(字节) */
    private const val MAX_FILE_SIZE = 500L * 1024 * 1024

    /** 正在显示的询问弹框,由AppRootView显示 */
    var request by mutableStateOf<LocalSyncRequest?>(null)
        private set

    /** 正在上传的账号缓存名,同一个账号的歌曲依次上传 */
    private val runningNames = HashSet<String>()

    /** 正在上传的记录,上传结束之后才收到的进度不再显示 */
    private val uploadingKeys = HashSet<String>()

    private val scope = MainScope()

    /**
     * 请求失败
     * @param code HTTP状态码,网络错误时为0
     */
    private class UploadError(val code: Int, msg: String) : Exception(msg)

    /** 添加本地歌曲到歌单,按设置询问是否同步,一次添加多首时只询问一次 */
    fun add(musics: List<MusicModel>, favoriteId: Long, success: () -> Unit = {}) {
        val list = musics.filter { LocalMusicStore.favorite(it.id, favoriteId) == null }
        if (list.isEmpty()) {
            Toast.show(if (musics.size == 1) "歌单里已经有这首歌了" else "歌单里已经有这些歌了")
            return
        }
        val mode = LocalSyncMode.of(SettingStore.localSyncMode)
        if (mode != LocalSyncMode.ASK) {
            this.save(list, favoriteId, mode)
            success()
            return
        }
        this.request = LocalSyncRequest(list, canLocalOnly = true) {
            this.save(list, favoriteId, it)
            success()
        }
    }

    /** 同步已经在歌单里的本地歌曲 */
    fun sync(music: MusicModel, favoriteId: Long) {
        this.request = LocalSyncRequest(listOf(music), canLocalOnly = false) {
            this.save(listOf(music), favoriteId, it)
        }
    }

    /** 弹框里选择了同步方式 */
    fun onSelect(mode: LocalSyncMode) {
        val request = this.request ?: return
        this.request = null
        request.onSelect(mode)
    }

    /** 取消弹框,不加入歌单 */
    fun cancel() {
        this.request = null
    }

    /** 保存到歌单,需要同步的开始上传 */
    private fun save(musics: List<MusicModel>, favoriteId: Long, mode: LocalSyncMode) {
        val name = SettingStore.accountObjectName(LocalMusicStore.KEY_FAVORITE) ?: return
        val list = LocalMusicStore.favorites(name).toMutableList()
        val isPublic = mode == LocalSyncMode.UPLOAD_PUBLIC
        val state = if (mode == LocalSyncMode.LOCAL_ONLY) LocalFavoriteState.LOCAL else LocalFavoriteState.UPLOADING
        for (music in musics) {
            val index = list.indexOfFirst { !it.isRemoved && it.localId == music.id && it.favoriteId == favoriteId }
            if (index < 0) {
                list.add(LocalFavoriteModel(music.id, favoriteId, state, isPublic))
            } else if (list[index].state != LocalFavoriteState.UPLOADING) {
                list[index] = list[index].copy(state = state, isPublic = isPublic)
            }
        }
        LocalMusicStore.saveFavorites(list, name)
        this.start()
    }

    /** 上传当前账号等待上传的歌曲,App启动、登录、切换账号、从歌单移除时也调用 */
    fun start() {
        if (!SettingStore.isLogin) {
            return
        }
        val name = SettingStore.accountObjectName(LocalMusicStore.KEY_FAVORITE) ?: return
        if (runningNames.contains(name) || nextItem(name, emptySet()) == null) {
            return
        }
        runningNames.add(name)

        //上传过程中可能切换账号,一直使用开始时的服务器和票据
        val server = Server(SettingStore.domainNotNull, SettingStore.token)
        this.scope.launch {

            //这次没有删除成功的,下次再删除
            val failKeys = HashSet<String>()
            while (true) {
                val item = nextItem(name, failKeys) ?: break
                if (item.isRemoved) {
                    if (!deleteRemoved(item, name, server)) {
                        failKeys.add(item.key)
                    }
                } else {
                    upload(item, name, server)
                }
            }
            runningNames.remove(name)
        }
    }

    /** 下一条要处理的记录:已经移除的先删除,再上传等待上传的 */
    private fun nextItem(name: String, skipKeys: Set<String>): LocalFavoriteModel? {
        val list = LocalMusicStore.favorites(name)
        return list.firstOrNull { it.isRemoved && it.key !in skipKeys }
            ?: list.firstOrNull { !it.isRemoved && it.state == LocalFavoriteState.UPLOADING }
    }

    /** 已经从歌单移除的,删除服务器上的歌曲之后再删除记录,没有网络等可以重试的错误返回false */
    private suspend fun deleteRemoved(item: LocalFavoriteModel, name: String, server: Server): Boolean {
        val musicId = item.musicId
        if (musicId != null) {
            try {
                server.post(ApiConst.MUSIC_UPLOAD_DELETE, mapOf("id" to "$musicId"))
            } catch (e: UploadError) {

                //403、404:已经不存在,或者合并到了别人的歌曲
                if (e.code != 403 && e.code != 404) {
                    return false
                }
            }
        }
        this.drop(item, name)
        this.refresh(name)
        return true
    }

    /** 上传一首歌并添加到歌单 */
    private suspend fun upload(item: LocalFavoriteModel, name: String, server: Server) {
        try {
            var musicId = item.musicId
            if (musicId == null) {
                val music = LocalMusicStore.list.firstOrNull { it.id == item.localId }
                if (music == null) {//本地歌曲已经在其他账号里删除了
                    this.drop(item, name)
                    return
                }
                val file = LocalMusicStore.file(music) ?: throw UploadError(0, "本地文件不存在")
                if (file.length() > MAX_FILE_SIZE) {
                    throw UploadError(0, "文件超过500MB,不能上传")
                }
                uploadingKeys.add(item.key)
                LocalMusicStore.setProgress(item.localId, 0)

                //必须明确传isPublic,不传时服务器按公开处理
                val query = mapOf(
                    "name" to "${-item.localId}.${file.extension}", "isPublic" to item.isPublic.toString(),
                    "title" to music.nameText.take(300), "artist" to music.artist?.take(128), "album" to music.album?.take(128),
                )
                musicId = server.upload(file, query) { progress ->
                    scope.launch {
                        if (item.key in uploadingKeys) {
                            LocalMusicStore.setProgress(item.localId, progress)
                        }
                    }
                }.also { id ->
                    this.update(item, name) { it.copy(musicId = id, uploadedPublic = item.isPublic) }
                }
            } else if (item.uploadedPublic != item.isPublic) {

                //上传之后添加到歌单失败,重试时换了公开范围
                server.post(ApiConst.MUSIC_UPLOAD_VISIBILITY, mapOf("id" to "$musicId", "isPublic" to item.isPublic.toString()))
                this.update(item, name) { it.copy(uploadedPublic = item.isPublic) }
            }

            //上传过程中从歌单移除了,接下来由deleteRemoved删除服务器上的
            if (this.isRemoved(item, name)) {
                return
            }
            try {
                server.post(ApiConst.FAVORITE_ADD_MUSIC, mapOf("favoriteId" to "${item.favoriteId}", "musicId" to "$musicId"))
            } catch (e: UploadError) {

                //上次已经添加成功但是没有收到结果,当作成功
                if (e.code != 500 || e.message?.contains("歌单里已经有这首歌") != true) {
                    throw e
                }
            }
            if (this.isRemoved(item, name)) {
                return
            }
            this.drop(item, name)
            this.refresh(name)
        } catch (e: UploadError) {
            this.update(item, name) {

                //已经上传的歌曲在服务器上不存在了(被合并、删除),重试时重新上传
                val isNotFound = e.code == 404 || (e.code == 500 && e.message?.contains("歌曲不存在") == true)
                val isGone = isNotFound && item.musicId != null
                it.copy(
                    state = LocalFavoriteState.FAILED,
                    musicId = if (isGone) null else it.musicId,
                    uploadedPublic = if (isGone) null else it.uploadedPublic,
                )
            }
            if (!this.isRemoved(item, name)) {
                Toast.show(e.message ?: "歌曲上传失败")
            }
        } finally {
            uploadingKeys.remove(item.key)
            LocalMusicStore.setProgress(item.localId, null)
        }
    }

    /** 修改一条记录 */
    private fun update(item: LocalFavoriteModel, name: String, change: (LocalFavoriteModel) -> LocalFavoriteModel) {
        LocalMusicStore.saveFavorites(LocalMusicStore.favorites(name).map { if (it.key == item.key) change(it) else it }, name)
    }

    /** 删除一条记录 */
    private fun drop(item: LocalFavoriteModel, name: String) {
        LocalMusicStore.saveFavorites(LocalMusicStore.favorites(name).filter { it.key != item.key }, name)
    }

    /** 是否已经从歌单移除 */
    private fun isRemoved(item: LocalFavoriteModel, name: String): Boolean {
        return LocalMusicStore.favorites(name).firstOrNull { it.key == item.key }?.isRemoved != false
    }

    /** 没有切换账号时刷新歌单 */
    private fun refresh(name: String) {
        if (SettingStore.accountObjectName(LocalMusicStore.KEY_FAVORITE) == name) {
            FavoriteStore.loadInBackground()
            MusicStore.loadInBackground()
        }
    }

    /**
     * 上传时使用的服务器和票据
     */
    private class Server(private val domain: String, private val token: String) {

        /** 上传文件,返回歌曲ID */
        suspend fun upload(file: File, query: Map<String, String?>, onProgress: (percent: Int) -> Unit): Long = withContext(Dispatchers.IO) {
            val body = request(ApiConst.MUSIC_UPLOAD + "?" + encode(query), "application/octet-stream", 60_000) { connection ->
                val total = file.length()
                connection.setFixedLengthStreamingMode(total)
                file.inputStream().use { input ->
                    connection.outputStream.use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var sent = 0L
                        var lastPercent = 0
                        while (true) {
                            val length = input.read(buffer)
                            if (length < 0) {
                                break
                            }
                            output.write(buffer, 0, length)
                            sent += length

                            //每10%通知一次
                            val percent = (sent * 10 / maxOf(total, 1)).toInt() * 10
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onProgress(percent)
                            }
                        }
                    }
                }
            }
            body.trim().toLongOrNull() ?: throw UploadError(0, "服务器返回数据格式不正确")
        }

        /** 提交表单 */
        suspend fun post(path: String, parameter: Map<String, String?>) {
            withContext(Dispatchers.IO) {
                request(path, "application/x-www-form-urlencoded", 15_000) { connection ->
                    val data = encode(parameter).toByteArray()
                    connection.setFixedLengthStreamingMode(data.size)
                    connection.outputStream.use { it.write(data) }
                }
            }
        }

        /** 发起请求,返回内容的文字,失败时抛出UploadError */
        private fun request(path: String, contentType: String, readTimeout: Int, writeBody: (HttpURLConnection) -> Unit): String {
            val connection = try {
                URL(this.domain + path).openConnection() as HttpURLConnection
            } catch (e: Exception) {
                throw UploadError(0, "服务器地址不正确")
            }
            try {
                connection.requestMethod = "POST"
                connection.connectTimeout = 15_000
                connection.readTimeout = readTimeout
                connection.useCaches = false
                connection.doOutput = true
                connection.setRequestProperty("Authorization", "Bearer " + this.token)
                connection.setRequestProperty("Content-Type", contentType)
                writeBody(connection)
                val code = connection.responseCode
                val stream = if (code >= 400) connection.errorStream else connection.inputStream
                val body = stream?.use { String(it.readBytes()) } ?: ""
                if (code != 200) {
                    throw UploadError(code, errorMessage(code, body))
                }
                return body
            } catch (e: IOException) {
                throw UploadError(0, "歌曲上传失败,请检查网络")
            } finally {
                connection.disconnect()
            }
        }

        /** 失败的提示 */
        private fun errorMessage(code: Int, body: String): String {
            return when (code) {
                401 -> "登录已失效,歌曲上传失败"
                403 -> "当前账号没有上传权限"
                404 -> "歌单或歌曲不存在,歌曲上传失败"
                413 -> "文件太大,歌曲上传失败"
                500 -> {
                    if (body.startsWith("{")) {

                        //字段错误
                        val data = runCatching { JSONObject(body).getJSONObject("data") }.getOrNull()
                        data?.keys()?.asSequence()?.firstNotNullOfOrNull { data.optJSONArray(it)?.optString(0) } ?: "歌曲上传失败"
                    } else {
                        body.take(100).ifEmpty { "歌曲上传失败" }
                    }
                }

                else -> "歌曲上传失败"
            }
        }

        private fun encode(parameter: Map<String, String?>): String {
            return parameter.entries.filter { it.value != null }.joinToString("&") {
                it.key + "=" + URLEncoder.encode(it.value, "UTF-8").replace("+", "%20")
            }
        }
    }
}

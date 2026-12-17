package cn.dairo.music.extension

import cn.dairo.music.api.model.MusicFileModel
import cn.dairo.music.api.model.MusicModel
import cn.dairo.music.store.SettingStore
import cn.dairo.music.util.ServerConfig

/** 是否本地歌曲 */
val MusicModel.isLocal: Boolean
    get() = this.id < 0

/** 显示的歌名 */
val MusicModel.nameText: String
    get() = this.name ?: "未知歌曲"

/** 显示的歌手 */
val MusicModel.artistText: String
    get() = this.artist ?: "未知歌手"

/** 歌手和专辑 */
val MusicModel.artistAlbumText: String
    get() {
        val album = this.album
        if (album.isNullOrEmpty()) {
            return this.artistText
        }
        return this.artistText + " - " + album
    }

/** 是否同一首歌,采集平台的歌曲ID为0,用采集参数判断 */
fun MusicModel.isSameMusic(other: MusicModel): Boolean {
    if (this.id != 0L || other.id != 0L) {
        return this.id == other.id
    }
    return this.collect?.platform == other.collect?.platform && this.collect?.extra == other.collect?.extra
}

/** 是否已经采集完成,有歌曲文件 */
val MusicModel.hasFile: Boolean
    get() = !this.files.isNullOrEmpty()

/** 无损音质的文件格式,m4a可能是有损的AAC,不算无损 */
private val LOSSLESS_FORMATS = setOf("flac", "wav", "ape")

/** 是否无损文件,按格式判断;服务器的bitRate是文件的真实比特率,不能用来判断无损 */
val MusicFileModel.isLossless: Boolean
    get() = LOSSLESS_FORMATS.contains(this.format.lowercase())

/** 比较音质时使用的值:无损文件取BIT_RATE_LOSSLESS,其他文件取比特率;和设置的目标音质比较 */
val MusicFileModel.qualityRate: Int
    get() = if (this.isLossless) SettingStore.BIT_RATE_LOSSLESS else (this.bitRate ?: 0)

/** 按音质从低到高比较文件,同为无损时再按比特率比较 */
val MusicFileModel.Companion.qualityComparator: Comparator<MusicFileModel>
    get() = compareBy<MusicFileModel> { it.qualityRate }.thenBy { it.bitRate ?: 0 }

/** 最高音质的文件,还没有采集完成时为null */
val MusicModel.maxQualityFile: MusicFileModel?
    get() = this.files?.maxWithOrNull(MusicFileModel.qualityComparator)

/**
 * 可以在线播放、下载的文件,按音质从低到高排序
 * 只从有播放地址的文件里选;非VIP只能用最低音质(标准音质),歌单等本地缓存的歌曲信息可能是VIP到期之前获取的,这里也要限制
 */
val MusicModel.playableFiles: List<MusicFileModel>
    get() {
        val files = (this.files ?: emptyList()).filter { it.url != null }.sortedWith(MusicFileModel.qualityComparator)
        return if (ServerConfig.isVipLimited) files.take(1) else files
    }

/** 下载选项里列出的文件:有播放地址的,和非VIP时只有VIP才能下载的(显示VIP标记),按音质从低到高排序 */
val MusicModel.downloadFiles: List<MusicFileModel>
    get() = (this.files ?: emptyList()).filter { it.url != null || it.vipOnly == true }.sortedWith(MusicFileModel.qualityComparator)

/** 按目标音质选择歌曲文件:不超过目标音质的最高音质,所有文件都超过时选最低音质;目标为BIT_RATE_LOSSLESS时可以选到无损文件 */
fun MusicModel.file(bitRate: Int): MusicFileModel? {
    val files = this.playableFiles
    return files.lastOrNull { it.qualityRate <= bitRate } ?: files.firstOrNull()
}

/** 按设置的播放音质选择的歌曲文件 */
val MusicModel.settingFile: MusicFileModel?
    get() = this.file(bitRate = SettingStore.bitRate)

/** 按文件ID找歌曲文件 */
fun MusicModel.file(id: Long): MusicFileModel? {
    return this.files?.firstOrNull { it.id == id }
}

/** 列表里使用的唯一标识,同一首歌在不同歌单里也算不同的条目 */
val MusicModel.listId: String
    get() {
        if (this.id != 0L) {
            return "${this.id}-${this.favoriteId ?: 0}"
        }
        return "${this.collect?.platform ?: ""}-${this.collect?.extra ?: ""}"
    }

/** 获取文件音质的文字说明,无损按格式判断,其他按比特率 */
fun MusicModel.Companion.qualityText(file: MusicFileModel?): String {
    if (file == null) {
        return "未知"
    }
    if (file.isLossless) {
        return "无损"
    }
    val bitRate = file.bitRate
    if (bitRate == null || bitRate <= 0) {
        return "未知"
    }
    if (bitRate >= 320) {
        return "超高品质(${bitRate}K)"
    }
    if (bitRate > 128) {
        return "高品质(${bitRate}K)"
    }
    return "标准(${bitRate}K)"
}

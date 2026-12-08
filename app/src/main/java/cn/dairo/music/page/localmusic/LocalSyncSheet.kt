package cn.dairo.music.page.localmusic

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.dairo.music.components.rememberFullSheetState
import cn.dairo.music.extension.groupedBackground
import cn.dairo.music.extension.nameText
import cn.dairo.music.extension.primaryText
import cn.dairo.music.extension.secondaryGroupedBackground
import cn.dairo.music.extension.secondaryText
import cn.dairo.music.extension.theme
import cn.dairo.music.store.SettingStore
import cn.dairo.music.util.LocalSyncMode
import cn.dairo.music.util.LocalSyncRequest
import cn.dairo.music.util.LocalSyncUtil

/**
 * 本地歌曲添加到歌单时,询问是否同步到服务器、是否公开,关闭时不加入歌单
 * 放在根视图里,没有询问时不显示
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocalSyncSheet() {
    val request = LocalSyncUtil.request ?: return
    key(request) {
        ModalBottomSheet(
            onDismissRequest = LocalSyncUtil::cancel,
            sheetState = rememberFullSheetState(),
            dragHandle = null,
            containerColor = Color.groupedBackground,
        ) {
            Content(request)
        }
    }
}

@Composable
private fun Content(request: LocalSyncRequest) {

    /** 是否公开 */
    var isPublic by remember { mutableStateOf(false) }

    /** 下次不再提示 */
    var isRemember by remember { mutableStateOf(false) }

    /** 选择,勾选了"下次不再提示"时记住 */
    val select = { mode: LocalSyncMode ->
        if (isRemember) {
            SettingStore.localSyncMode = mode.value
        }
        LocalSyncUtil.onSelect(mode)
    }
    val name = if (request.musics.size == 1) "《" + request.musics.first().nameText + "》" else "${request.musics.size}首歌曲"
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "同步到服务器？",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = Color.primaryText,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = LocalSyncUtil::cancel) {
                Icon(Icons.Default.Cancel, contentDescription = "关闭", tint = Color.secondaryText)
            }
        }
        Text(name + "将上传到：" + SettingStore.domainNotNull, style = MaterialTheme.typography.bodyMedium, color = Color.secondaryText)
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.secondaryGroupedBackground)) {
            Option("仅自己可见", "其他人在App里搜索不到,也不能播放", !isPublic) { isPublic = false }
            HorizontalDivider(Modifier.padding(start = 16.dp), thickness = 0.5.dp)
            Option("公开", "服务器上的其他人也能搜索和播放", isPublic) { isPublic = true }
        }
        if (isPublic) {
            Text("请确认你有权公开这些歌曲", style = MaterialTheme.typography.bodySmall, color = Color(0xFFFF9500))
        }
        if (request.canLocalOnly) {
            Row(
                Modifier.toggleable(isRemember, role = Role.Checkbox) { isRemember = it },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(isRemember, onCheckedChange = null)
                Text("下次不再提示", style = MaterialTheme.typography.bodyMedium, color = Color.secondaryText, modifier = Modifier.padding(start = 8.dp))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (request.canLocalOnly) {
                OutlinedButton(onClick = { select(LocalSyncMode.LOCAL_ONLY) }, modifier = Modifier.weight(1f)) {
                    Text("只保存在本机", color = Color.primaryText)
                }
            }
            Button(
                onClick = { select(if (isPublic) LocalSyncMode.UPLOAD_PUBLIC else LocalSyncMode.UPLOAD_PRIVATE) },
                colors = ButtonDefaults.buttonColors(containerColor = Color.theme, contentColor = Color.White),
                modifier = Modifier.weight(1f),
            ) {
                Text("同步")
            }
        }
    }
}

/** 一个选项 */
@Composable
private fun Option(title: String, detail: String, isSelected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(isSelected, role = Role.RadioButton, onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = Color.primaryText)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = Color.secondaryText)
        }
        RadioButton(isSelected, onClick = null)
    }
}

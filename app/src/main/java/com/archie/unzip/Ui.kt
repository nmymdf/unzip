package com.archie.unzip

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val Navy = Color(0xFF0E1A33)
val CardC = Color(0xFF1A2A4A)
val Gold = Color(0xFFE8C468)
val Muted = Color(0xFF9AA6C0)
val LineC = Color(0xFF2A3A5C)
val RedC = Color(0xFFFF7B7B)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = darkColorScheme(primary = Gold, background = Navy, surface = CardC), content = content)
}

@Composable
fun App(ui: UiState, a: Actions) {
    val o = ui.open
    if (o == null) HomeScreen(ui, a) else OpenScreen(o, a)
}

// ───────────────────────── 共用元件 ─────────────────────────

@Composable
fun Header(version: String) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("解壓縮小幫手", color = Gold, fontSize = 30.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
        Text(
            "作者：ArchieKUO　v$version", color = Gold, fontSize = 16.sp, fontStyle = FontStyle.Italic,
            textAlign = TextAlign.Center, modifier = Modifier.padding(top = 2.dp),
        )
    }
}

@Composable
fun GoldButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.fillMaxWidth().height(62.dp).clip(RoundedCornerShape(14.dp)).background(Gold).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = Navy, fontSize = 22.sp, fontWeight = FontWeight.Medium) }
}

@Composable
fun OutlineButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.fillMaxWidth().height(58.dp).clip(RoundedCornerShape(14.dp))
            .border(2.dp, Gold, RoundedCornerShape(14.dp)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = Gold, fontSize = 20.sp) }
}

@Composable
fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(CardC).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally, content = content,
    )
}

/** 勾選框：0 沒勾、1 部分、2 全勾 */
@Composable
fun CheckBox(state: Int, onClick: () -> Unit) {
    Box(Modifier.size(52.dp).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(30.dp).clip(RoundedCornerShape(7.dp))
                .background(if (state == 2) Gold else Color.Transparent)
                .border(2.dp, if (state == 0) Muted else Gold, RoundedCornerShape(7.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (state == 2) Icon(Icons.Filled.Check, null, tint = Navy, modifier = Modifier.size(24.dp))
            if (state == 1) Box(Modifier.size(width = 16.dp, height = 4.dp).background(Gold))
        }
    }
}

@Composable
fun Screen(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().background(Navy).safeDrawingPadding().padding(horizontal = 16.dp, vertical = 10.dp), content = content)
}

// ───────────────────────── 首頁：手機裡的壓縮檔 ─────────────────────────

@Composable
fun HomeScreen(ui: UiState, a: Actions) {
    Screen {
        Header(ui.version)
        if (!ui.hasPermission) {
            Card {
                Icon(Icons.Filled.Lock, null, tint = Gold, modifier = Modifier.size(48.dp))
                Spacer(Modifier.height(10.dp))
                Text("需要「存取所有檔案」", color = Color.White, fontSize = 22.sp, textAlign = TextAlign.Center)
                Spacer(Modifier.height(8.dp))
                Text(
                    "才能找到手機裡的壓縮檔，並把解出來的檔案放到「下載」資料夾。",
                    color = Muted, fontSize = 17.sp, textAlign = TextAlign.Center, lineHeight = 26.sp,
                )
                Spacer(Modifier.height(18.dp))
                GoldButton("允許存取檔案", a.grant)
            }
            Spacer(Modifier.weight(1f))
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("手機裡的壓縮檔（${ui.files.size}）", color = Muted, fontSize = 18.sp, modifier = Modifier.weight(1f))
                Box(Modifier.size(52.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = a.refresh), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Refresh, "重新整理", tint = Gold, modifier = Modifier.size(30.dp))
                }
            }
            Spacer(Modifier.height(6.dp))
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    ui.files.isEmpty() && ui.scanning -> Center { CircularProgressIndicator(color = Gold); Spacer(Modifier.height(12.dp)); Text("尋找中…", color = Muted, fontSize = 18.sp) }
                    ui.files.isEmpty() -> Center {
                        Text("手機裡找不到壓縮檔", color = Color.White, fontSize = 20.sp)
                        Spacer(Modifier.height(6.dp))
                        Text("可以按下面的按鈕自己選", color = Muted, fontSize = 17.sp)
                    }
                    else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(ui.files, key = { it.path }) { f -> FileRow(f) { a.openFile(f) } }
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        OutlineButton("從其他資料夾選檔", a.pick)
    }
}

@Composable
private fun Center(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally, content = content)
}

@Composable
fun FileRow(f: ArcFile, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(CardC).clickable(onClick = onClick)
            .heightIn(min = 76.dp).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_zip), null, tint = Gold, modifier = Modifier.size(34.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(f.name, color = Color.White, fontSize = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 26.sp)
            Text("${f.folder}｜${fmtSize(f.size)}｜${fmtDate(f.time)}", color = Muted, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

// ───────────────────────── 打開壓縮檔 ─────────────────────────

@Composable
fun OpenScreen(o: OpenUi, a: Actions) {
    Screen {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)).clickable(enabled = o.phase != Phase.WORKING, onClick = a.back), contentAlignment = Alignment.Center) {
                if (o.phase != Phase.WORKING) Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = Gold, modifier = Modifier.size(32.dp))
            }
            Text(
                o.name, color = Gold, fontSize = 21.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center,
                maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 27.sp, modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.size(56.dp))
        }
        Spacer(Modifier.height(10.dp))
        when (o.phase) {
            Phase.LOADING -> Box(Modifier.weight(1f)) { Center { CircularProgressIndicator(color = Gold); Spacer(Modifier.height(14.dp)); Text("讀取中…", color = Muted, fontSize = 19.sp) } }
            Phase.ERROR -> {
                Card {
                    Icon(Icons.Filled.Warning, null, tint = RedC, modifier = Modifier.size(48.dp))
                    Spacer(Modifier.height(10.dp))
                    Text(o.error, color = Color.White, fontSize = 19.sp, textAlign = TextAlign.Center, lineHeight = 28.sp)
                }
                Spacer(Modifier.weight(1f))
                GoldButton("回到清單", a.back)
            }
            Phase.PASSWORD -> PasswordPane(o, a)
            Phase.BROWSE -> BrowsePane(o, a)
            Phase.WORKING -> WorkingPane(o, a)
            Phase.DONE -> DonePane(o, a)
        }
    }
}

@Composable
private fun ColumnScope.PasswordPane(o: OpenUi, a: Actions) {
    var pw by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { try { focus.requestFocus() } catch (_: Exception) {} }
    Card {
        Icon(Icons.Filled.Lock, null, tint = Gold, modifier = Modifier.size(48.dp))
        Spacer(Modifier.height(8.dp))
        Text("這個壓縮檔有密碼", color = Color.White, fontSize = 23.sp)
        Spacer(Modifier.height(6.dp))
        Text(
            if (o.pwError) "密碼不對，請再試一次" else "請輸入密碼",
            color = if (o.pwError) RedC else Muted, fontSize = 18.sp,
        )
        Spacer(Modifier.height(16.dp))
        BasicTextField(
            value = pw, onValueChange = { pw = it }, singleLine = true,
            textStyle = TextStyle(color = Color.White, fontSize = 24.sp, textAlign = TextAlign.Center),
            cursorBrush = SolidColor(Gold),
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (pw.isNotEmpty()) a.submitPassword(pw) }),
            modifier = Modifier.fillMaxWidth().focusRequester(focus).clip(RoundedCornerShape(12.dp)).background(Navy)
                .border(2.dp, if (o.pwError) RedC else Gold, RoundedCornerShape(12.dp)).padding(vertical = 14.dp, horizontal = 12.dp),
        )
        Spacer(Modifier.height(18.dp))
        GoldButton("確定", { if (pw.isNotEmpty()) a.submitPassword(pw) })
        Spacer(Modifier.height(10.dp))
        OutlineButton("取消", a.back)
    }
    Spacer(Modifier.weight(1f))
}

@Composable
private fun ColumnScope.BrowsePane(o: OpenUi, a: Actions) {
    val t = o.tree ?: return
    val all = t.allFiles
    val selCount = o.selected.size
    val allState = when { selCount == 0 -> 0; all.all { it in o.selected } -> 2; else -> 1 }
    Text(
        "共 ${all.size} 個檔案｜${fmtSize(t.totalSize)}", color = Muted, fontSize = 17.sp,
        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
    )
    if (o.isZip) {
        Text(
            "檔名亂碼？按這裡換編碼（${o.charset}）", color = Gold, fontSize = 15.sp, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = a.changeCharset).padding(vertical = 6.dp),
        )
    }
    // 工具列：全選 + 目前位置
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        CheckBox(allState, a.toggleAll)
        Text(if (selCount == 0) "全選" else "已勾 $selCount 個", color = Color.White, fontSize = 18.sp)
        Spacer(Modifier.weight(1f))
        if (o.dir.isNotEmpty()) {
            Icon(painterResource(R.drawable.ic_folder_open), null, tint = Muted, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(6.dp))
            Text(o.dir.substringAfterLast('/'), color = Muted, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        }
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(LineC))
    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
        items(t.list(o.dir), key = { it.path + it.isDir }) { n ->
            val c = n.files.count { it in o.selected }
            val st = when { c == 0 -> 0; c == n.files.size -> 2; else -> 1 }
            NodeRow(n, st, onCheck = { a.toggle(n) }, onClick = { if (n.isDir) a.enterDir(n.path) else a.toggle(n) })
        }
    }
    Spacer(Modifier.height(10.dp))
    GoldButton("全部解壓縮", a.extractAll)
    Spacer(Modifier.height(10.dp))
    OutlineButton(if (selCount == 0) "只解勾選的" else "只解勾選的（$selCount）", a.extractSelected)
    Text(
        "解到：${o.dest}", color = Muted, fontSize = 15.sp, textAlign = TextAlign.Center, maxLines = 2,
        overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    )
}

@Composable
fun NodeRow(n: Node, state: Int, onCheck: () -> Unit, onClick: () -> Unit) {
    Column {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 68.dp).padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CheckBox(state, onCheck)
            Icon(
                painterResource(if (n.isDir) R.drawable.ic_folder else R.drawable.ic_file), null,
                tint = if (n.isDir) Gold else Muted, modifier = Modifier.size(30.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(n.name, color = Color.White, fontSize = 19.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 25.sp)
                Text(
                    if (n.isDir) "${n.files.size} 個檔案｜${fmtSize(n.size)}" else fmtSize(n.size),
                    color = Muted, fontSize = 14.sp,
                )
            }
            if (n.isDir) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Muted, modifier = Modifier.size(30.dp))
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(LineC))
    }
}

@Composable
private fun ColumnScope.WorkingPane(o: OpenUi, a: Actions) {
    val frac = if (o.progTotal > 0) (o.progDone.toFloat() / o.progTotal).coerceIn(0f, 1f) else -1f
    Spacer(Modifier.weight(0.3f))
    Card {
        Text("解壓縮中…", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(10.dp))
        Text(o.progName.ifEmpty { " " }, color = Muted, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(16.dp))
        if (frac >= 0f) {
            LinearProgressIndicator(progress = { frac }, color = Gold, trackColor = LineC, modifier = Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp)))
            Spacer(Modifier.height(12.dp))
            Text("${Math.round(frac * 100)}%", color = Gold, fontSize = 30.sp, fontWeight = FontWeight.Medium)
            Text("${fmtSize(o.progDone)} / ${fmtSize(o.progTotal)}", color = Muted, fontSize = 16.sp)
        } else {
            LinearProgressIndicator(color = Gold, trackColor = LineC, modifier = Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp)))
            Spacer(Modifier.height(12.dp))
            Text(fmtSize(o.progDone), color = Muted, fontSize = 16.sp)
        }
    }
    Spacer(Modifier.weight(1f))
    OutlineButton("取消", a.cancel)
}

@Composable
private fun ColumnScope.DonePane(o: OpenUi, a: Actions) {
    Spacer(Modifier.weight(0.3f))
    Card {
        Icon(Icons.Filled.CheckCircle, null, tint = Gold, modifier = Modifier.size(80.dp))
        Spacer(Modifier.height(12.dp))
        Text("解壓縮完成", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(6.dp))
        Text("共解出 ${o.doneCount} 個檔案", color = Gold, fontSize = 20.sp)
        Spacer(Modifier.height(10.dp))
        Text("放在：${o.dest}", color = Muted, fontSize = 16.sp, textAlign = TextAlign.Center, lineHeight = 24.sp)
    }
    Spacer(Modifier.weight(1f))
    GoldButton("打開資料夾", a.openFolder)
    Spacer(Modifier.height(10.dp))
    OutlineButton("回到清單", a.back)
}

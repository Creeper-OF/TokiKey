package cn.tokikey.android.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.tokikey.android.BuildConfig
import cn.tokikey.android.R

@Composable
fun TabletSidebar(
    palette: BlinkPalette,
    totalCount: Int,
    pinnedCount: Int,
    trashCount: Int,
    groups: List<String>,
    filterTag: String,
    hasUpdateBadge: Boolean,
    updateChannelTag: String = "",
    onSelectFilter: (String) -> Unit,
    onOpenQrGallery: () -> Unit,
    onOpenAppearance: () -> Unit,
    onOpenIo: () -> Unit,
    onOpenPrivacy: () -> Unit,
    onOpenSync: () -> Unit,
    onOpenTrash: () -> Unit,
    onCheckUpdate: () -> Unit,
) {
    Column(
        modifier = Modifier
            .width(224.dp)
            .fillMaxHeight()
            .padding(start = 12.dp, top = 8.dp, bottom = 12.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(palette.card)
            .border(1.dp, palette.cardBorder, RoundedCornerShape(16.dp))
            .padding(12.dp),
    ) {
        SidebarPanelContent(
            palette = palette,
            totalCount = totalCount,
            pinnedCount = pinnedCount,
            trashCount = trashCount,
            groups = groups,
            filterTag = filterTag,
            hasUpdateBadge = hasUpdateBadge,
            updateChannelTag = updateChannelTag,
            onSelectFilter = onSelectFilter,
            onOpenQrGallery = onOpenQrGallery,
            onOpenAppearance = onOpenAppearance,
            onOpenIo = onOpenIo,
            onOpenPrivacy = onOpenPrivacy,
            onOpenSync = onOpenSync,
            onOpenTrash = onOpenTrash,
            onCheckUpdate = onCheckUpdate,
        )
    }
}

@Composable
fun AppDrawerSheet(
    palette: BlinkPalette,
    totalCount: Int,
    pinnedCount: Int,
    trashCount: Int,
    groups: List<String>,
    filterTag: String,
    hasUpdateBadge: Boolean,
    updateChannelTag: String = "",
    onSelectFilter: (String) -> Unit,
    onOpenQrGallery: () -> Unit,
    onOpenAppearance: () -> Unit,
    onOpenIo: () -> Unit,
    onOpenPrivacy: () -> Unit,
    onOpenSync: () -> Unit,
    onOpenTrash: () -> Unit,
    onCheckUpdate: () -> Unit,
) {
    ModalDrawerSheet(
        drawerContainerColor = palette.bg,
        drawerContentColor = palette.textPrimary,
        modifier = Modifier.width(276.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            SidebarPanelContent(
                palette = palette,
                totalCount = totalCount,
                pinnedCount = pinnedCount,
                trashCount = trashCount,
                groups = groups,
                filterTag = filterTag,
                hasUpdateBadge = hasUpdateBadge,
                updateChannelTag = updateChannelTag,
                onSelectFilter = onSelectFilter,
                onOpenQrGallery = onOpenQrGallery,
                onOpenAppearance = onOpenAppearance,
                onOpenIo = onOpenIo,
                onOpenPrivacy = onOpenPrivacy,
                onOpenSync = onOpenSync,
                onOpenTrash = onOpenTrash,
                onCheckUpdate = onCheckUpdate,
            )
        }
    }
}

@Composable
private fun ColumnScope.SidebarPanelContent(
    palette: BlinkPalette,
    totalCount: Int,
    pinnedCount: Int,
    trashCount: Int,
    groups: List<String>,
    filterTag: String,
    hasUpdateBadge: Boolean,
    updateChannelTag: String,
    onSelectFilter: (String) -> Unit,
    onOpenQrGallery: () -> Unit,
    onOpenAppearance: () -> Unit,
    onOpenIo: () -> Unit,
    onOpenPrivacy: () -> Unit,
    onOpenSync: () -> Unit,
    onOpenTrash: () -> Unit,
    onCheckUpdate: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
    ) {
        Image(painterResource(R.drawable.tokikey_logo), contentDescription = "时之钥", modifier = Modifier.size(32.dp))
        Spacer(Modifier.width(10.dp))
        Column {
            Text("时之钥", color = palette.textPrimary, fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "v${BuildConfig.VERSION_NAME}" + if (!BuildConfig.ALLOW_NETWORK) " · 纯离线" else "",
                color = palette.textSecondary,
                fontSize = 11.sp,
            )
        }
    }

    Spacer(Modifier.height(10.dp))

    Column(
        modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        SidebarNavItem("全部令牌", "$totalCount", filterTag == "all", palette) { onSelectFilter("all") }
        SidebarNavItem("星标置顶", "$pinnedCount", filterTag == "pinned", palette) { onSelectFilter("pinned") }

        if (groups.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text("分组", color = palette.textSecondary, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp))
            for (g in groups) {
                SidebarNavItem(g, null, filterTag == "group:$g", palette) { onSelectFilter("group:$g") }
            }
        }
    }

    HorizontalDivider(color = palette.cardBorder, modifier = Modifier.padding(vertical = 8.dp))

    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        SidebarActionItem("从相册识码添加", palette, onClick = onOpenQrGallery)
        SidebarActionItem("最近删除 ($trashCount)", palette, onClick = onOpenTrash)
        SidebarActionItem("外观与背景壁纸", palette, onClick = onOpenAppearance)
        SidebarActionItem("导入与自由导出", palette, onClick = onOpenIo)
        SidebarActionItem("隐私与安全开关", palette, onClick = onOpenPrivacy)
        SidebarActionItem("自建同步服务端", palette, onClick = onOpenSync)
        SidebarActionItem(
            label = if (updateChannelTag.isNotBlank() && BuildConfig.ALLOW_NETWORK) "检查更新（$updateChannelTag）" else "检查更新",
            palette = palette,
            badge = hasUpdateBadge,
            onClick = onCheckUpdate,
        )
    }
}

@Composable
private fun SidebarNavItem(
    label: String,
    count: String?,
    selected: Boolean,
    palette: BlinkPalette,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) palette.accent.copy(alpha = 0.16f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = if (selected) palette.accent else palette.textPrimary,
            fontSize = 13.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (count != null) {
            Text(count, color = if (selected) palette.accent else palette.textSecondary, fontSize = 12.sp)
        }
    }
}

@Composable
private fun SidebarActionItem(
    label: String,
    palette: BlinkPalette,
    badge: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = palette.textSecondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (badge) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(palette.danger))
        }
    }
}

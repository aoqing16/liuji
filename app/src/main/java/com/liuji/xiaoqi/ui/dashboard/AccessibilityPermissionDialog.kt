package com.liuji.xiaoqi.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccessibilityNew
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.liuji.xiaoqi.ui.AccessibilityPromptKind
import com.liuji.xiaoqi.ui.theme.Accent
import com.liuji.xiaoqi.ui.theme.AccentSoft
import com.liuji.xiaoqi.ui.theme.CardBackground
import com.liuji.xiaoqi.ui.theme.PageBackground
import com.liuji.xiaoqi.ui.theme.ShapeCard
import com.liuji.xiaoqi.ui.theme.ShapeIconWell
import com.liuji.xiaoqi.ui.theme.Space
import com.liuji.xiaoqi.ui.theme.TextMuted
import com.liuji.xiaoqi.ui.theme.TextStrong

/**
 * 冷启动无障碍引导：视觉对齐「使用情况访问」权限页，交互为弹窗（去授权 / 取消）。
 */
@Composable
fun AccessibilityPermissionDialog(
    kind: AccessibilityPromptKind,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    if (kind == AccessibilityPromptKind.NONE) return
    val title: String
    val body: String
    val confirm: String
    when (kind) {
        AccessibilityPromptKind.NEED_ENABLE -> {
            title = "需要开启「留迹画面记录」"
            body = "画面记录依赖系统无障碍读取前台界面可见文字。请在无障碍列表中开启「留迹画面记录」。数据只保存在本机。"
            confirm = "去开启权限"
        }
        AccessibilityPromptKind.STALE -> {
            title = "无障碍已失效，请重新开启"
            body = "系统开关可能仍显示开启，但服务未真正连接，画面记录已暂停。请到无障碍设置中关掉再打开「留迹画面记录」。"
            confirm = "去重新开启"
        }
        AccessibilityPromptKind.NONE -> return
    }
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
        ),
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 400.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(CardBackground)
                .padding(horizontal = Space.xl, vertical = Space.xxl),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(ShapeIconWell)
                    .background(AccentSoft),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.AccessibilityNew,
                    contentDescription = null,
                    tint = Accent,
                    modifier = Modifier.size(32.dp),
                )
            }
            Spacer(Modifier.height(Space.lg))
            Text(
                text = title,
                color = TextStrong,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = body,
                color = TextMuted,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                lineHeight = 20.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(ShapeCard)
                    .background(PageBackground)
                    .padding(Space.md),
            )
            Spacer(Modifier.height(Space.xl))
            Button(
                onClick = onOpenSettings,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(confirm)
            }
            Spacer(Modifier.height(10.dp))
            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("取消")
            }
        }
    }
}

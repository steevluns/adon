package com.abdownloadmanager.android.pages.home

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import com.abdownloadmanager.shared.ui.widget.Text
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.abdownloadmanager.android.ui.menu.RenderMenuInSinglePage
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.ui.widget.rememberMyComponentRectPositionProvider

@Composable
fun RenderMainMenu(component: HomeComponent) {
    val mainMenuShowing by component.isMainMenuShowing.collectAsState()
    if (mainMenuShowing) {
        val onDismissRequest = {
            component.setIsMainMenuShowing(false)
        }
        val context = LocalContext.current
        Popup(
            popupPositionProvider = rememberMyComponentRectPositionProvider(
                anchor = Alignment.TopStart,
                alignment = Alignment.TopEnd,
                offset = DpOffset(x = 0.dp, y = (-8).dp)
            ),
            onDismissRequest = onDismissRequest,
            properties = PopupProperties(
                focusable = true,
            )
        ) {
            Column(Modifier.width(IntrinsicSize.Max)) {
                // Browser shortcut is the first entry in the download manager menu.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(myColors.surface)
                        .clickable {
                            onDismissRequest()
                            context.startActivity(
                                Intent().setClassName(
                                    context,
                                    "acr.browser.lightning.DefaultBrowserActivity"
                                )
                            )
                        }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("🌐", fontSize = 20.sp)
                    androidx.compose.foundation.layout.Spacer(Modifier.size(16.dp))
                    Text("المتصفح")
                }
                RenderMenuInSinglePage(
                    menu = component.mainMenu,
                    onDismissRequest = onDismissRequest,
                    modifier = Modifier,
                )
            }
        }
    }
}

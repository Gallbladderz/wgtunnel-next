package com.zaneschepke.wireguardautotunnel

import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.zaneschepke.wireguardautotunnel.data.geodata.DatAsset
import com.zaneschepke.wireguardautotunnel.data.geodata.DatSource
import com.zaneschepke.wireguardautotunnel.data.geodata.DatType
import com.zaneschepke.wireguardautotunnel.ui.screens.georouting.DeleteDatVersionButton
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DatVersionDeleteUiTest {
    @get:Rule val ui = createEmptyComposeRule()

    @Test
    fun deleteFollowsCatalogProtection() {
        val asset = DatAsset(
            id = "test",
            name = "Test",
            type = DatType.GEOSITE,
            source = DatSource.DOCUMENT,
            createdAt = 0,
            activeVersionId = "selected",
            previousVersionId = "previous",
            stagedVersionId = "staged",
        )
        var version by mutableStateOf("selected")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.startActivity(
            Intent(context, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK,
            ),
        )
        try {
            val settings = ui.onNodeWithContentDescription(context.getString(R.string.settings))
            ui.waitUntil(10_000) { settings.isDisplayed() }
            instrumentation.runOnMainSync {
                val activity = ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>().single()
                activity.setContent { DeleteDatVersionButton(asset, version, setOf("leased"), false) {} }
            }
            val delete = ui.onNodeWithText(context.getString(R.string.geo_delete_version))
            for (protected in listOf("selected", "previous", "leased")) {
                ui.runOnIdle { version = protected }
                delete.assertIsNotEnabled()
            }
            for (deletable in listOf("staged", "unused")) {
                ui.runOnIdle { version = deletable }
                delete.assertIsEnabled()
            }
        } finally {
            instrumentation.runOnMainSync {
                ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<MainActivity>().forEach { it.finish() }
            }
        }
    }
}

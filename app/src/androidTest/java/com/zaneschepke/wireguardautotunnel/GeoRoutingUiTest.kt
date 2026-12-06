package com.zaneschepke.wireguardautotunnel

import android.content.Intent
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.zaneschepke.wireguardautotunnel.data.repository.RoomRoutingProfileRepository
import com.zaneschepke.wireguardautotunnel.domain.model.RoutingAction
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class GeoRoutingUiTest {
    @get:Rule val ui = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Before
    fun openApp() {
        context.startActivity(
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
    }

    private val marker = "Geo UI ${UUID.randomUUID().toString().take(6)}"
    private val repository
        get() = GlobalContext.get().get<RoomRoutingProfileRepository>()

    @After
    fun cleanup() {
        try {
            runBlocking {
                repository
                    .observeProfiles()
                    .first()
                    .filter { it.draft.name.startsWith(marker) }
                    .forEach {
                        repository.delete(it.id, it.revision)
                    }
            }
        } finally {
            instrumentation.runOnMainSync {
                ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<MainActivity>()
                    .forEach { it.finish() }
            }
        }
    }

    @Test
    fun createEditMoveSaveAndDiscardDraft() {
        openProfiles()
        click(R.string.geo_create_profile)
        ui.onNodeWithTag("geo-profile-name").performTextInput(marker)
        addRule(R.string.geo_rule_full, "youtube.test", RoutingAction.VPN)
        addRule(R.string.geo_rule_domain, "direct.test", RoutingAction.DIRECT)
        hideKeyboard()
        scrollEditorTo(hasTestTag("geo-rule-2"))
        ui.onNodeWithTag("geo-move-up-2").assertIsDisplayed().performClick()
        ui.onNode(
                hasText("direct.test") and hasAnyAncestor(hasTestTag("geo-rule-1")),
            )
            .assertIsDisplayed()
        ui.onNodeWithTag("geo-save-profile").performClick()
        profileRow(marker)

        val saved = runBlocking {
            repository.observeProfiles().first().single { it.draft.name == marker }
        }
        assertEquals(listOf("direct.test", "youtube.test"), saved.rules.map { it.value })
        assertEquals(listOf(RoutingAction.DIRECT, RoutingAction.VPN), saved.rules.map { it.action })

        profileRow(marker).performClick()
        waitFor(label(R.string.geo_saved))
        scrollEditorTo(hasTestTag("geo-profile-name"))
        ui.onNodeWithTag("geo-profile-name").performTextInput(" unsaved")
        waitFor(label(R.string.geo_unsaved))
        hideKeyboard()
        ui.onNodeWithContentDescription(label(R.string.back)).performClick()
        waitFor(label(R.string.geo_unsaved_confirm))
        click(R.string.geo_discard)
        profileRow(marker)
        val current = runBlocking { repository.get(saved.id) }
        assertEquals(saved, current)
    }

    @Test
    fun invalidRuleKeepsDraftAndExternalRevisionRequiresReload() {
        val saved = runBlocking { repository.create(marker) }
        openProfiles()
        waitFor(marker)
        profileRow(marker).performClick()
        waitFor(label(R.string.geo_saved))
        addRule(R.string.geo_rule_regexp, "[", RoutingAction.BLOCK)
        ui.onNodeWithTag("geo-save-profile").performClick()
        waitFor(label(R.string.geo_invalid_rule))
        ui.waitUntil(10_000) {
            ui.onAllNodesWithText(label(R.string.geo_unsaved)).fetchSemanticsNodes().isNotEmpty() &&
                ui.onAllNodesWithText(label(R.string.geo_loading)).fetchSemanticsNodes().isEmpty()
        }
        assertEquals(saved, runBlocking { repository.get(saved.id) })

        val deleteRule = ui.onNodeWithContentDescription(label(R.string.geo_delete_rule))
        deleteRule.assertIsDisplayed().performClick()
        click(R.string.geo_delete)
        addRule(R.string.geo_rule_ip, "192.0.2.1", RoutingAction.VPN)
        runBlocking { repository.rename(saved.id, saved.revision, "$marker external") }
        ui.onNodeWithTag("geo-save-profile").performClick()
        waitFor(label(R.string.geo_conflict))
        click(R.string.geo_reload)
        waitFor(label(R.string.geo_reload_confirm))
        ui.onNode(
                hasText(label(R.string.geo_reload)) and
                    hasClickAction() and
                    hasAnyAncestor(isDialog()),
            )
            .performClick()
        waitFor("$marker external")
        assertTrue(runBlocking { repository.get(saved.id)!!.rules.isEmpty() })
    }

    @Test
    fun createQuicLabProfile() {
        val name = InstrumentationRegistry.getArguments().getString("geoUiSavedProfile")
        assumeTrue("Set geoUiSavedProfile on the isolated QUIC lab AVD", !name.isNullOrBlank())
        requireNotNull(name)
        check(runBlocking { repository.observeProfiles().first().none { it.draft.name == name } })

        openProfiles()
        click(R.string.geo_create_profile)
        ui.onNodeWithTag("geo-profile-name").performTextInput(name)
        addRule(R.string.geo_rule_full, "youtube.test", RoutingAction.VPN)
        addRule(R.string.geo_rule_full, "direct.test", RoutingAction.DIRECT)
        addRule(R.string.geo_rule_full, "blocked.test", RoutingAction.BLOCK)
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        ui.onNodeWithTag("geo-save-profile").performClick()
        profileRow(name)
        val profile = runBlocking {
            repository.observeProfiles().first().single { it.draft.name == name }
        }
        assertEquals(
            listOf("youtube.test", "direct.test", "blocked.test"),
            profile.rules.map { it.value },
        )
        assertEquals(
            listOf(RoutingAction.VPN, RoutingAction.DIRECT, RoutingAction.BLOCK),
            profile.rules.map { it.action },
        )
    }

    private fun openProfiles() {
        val geoTab = ui.onNodeWithContentDescription(label(R.string.geo_routing))
        ui.waitUntil(10_000) { geoTab.isDisplayed() }
        geoTab.performClick()
        geoTab.assertIsSelected()
        ui.onNodeWithContentDescription(label(R.string.back)).assertDoesNotExist()
        click(R.string.geo_profiles)
        waitFor(label(R.string.geo_create_profile))
        geoTab.assertDoesNotExist()
        ui.onNodeWithContentDescription(label(R.string.back)).assertIsDisplayed()
    }

    private fun addRule(type: Int, value: String, action: RoutingAction) {
        scrollEditorTo(hasText(label(R.string.geo_add_rule)))
        click(R.string.geo_add_rule)
        click(R.string.geo_rule_type)
        chooseOption(label(type))
        val field = ui.onNodeWithText(label(R.string.geo_value))
        field.performScrollTo().performTextClearance()
        field.performTextInput(value)
        click(R.string.geo_action)
        chooseOption(action.name)
        ui.onNodeWithTag("geo-save-rule").assertIsDisplayed().performClick()
    }

    private fun chooseOption(text: String) {
        val option =
            ui.onNode(
                hasText(text) and
                    hasClickAction() and
                    hasAnyAncestor(hasTestTag("geo-choice-sheet")),
            )
        ui.waitUntil(10_000) { option.isDisplayed() }
        option.performClick()
    }

    private fun profileRow(name: String): SemanticsNodeInteraction {
        val row =
            hasText(name) and hasClickAction() and hasAnyAncestor(hasTestTag("geo-profile-list"))
        val node = ui.onNode(row)
        ui.waitUntil(10_000) { ui.onNodeWithTag("geo-profile-list").isDisplayed() }
        if (!node.isDisplayed()) ui.onNodeWithTag("geo-profile-list").performScrollToNode(row)
        return node.assertIsDisplayed()
    }

    private fun scrollEditorTo(matcher: SemanticsMatcher) {
        if (!ui.onNode(matcher).isDisplayed()) {
            ui.onNodeWithTag("geo-profile-editor").performScrollToNode(matcher)
        }
    }

    private fun label(id: Int) = context.getString(id)

    private fun click(id: Int) {
        val node = ui.onNode(hasText(label(id)) and hasClickAction())
        waitFor(label(id))
        if (!node.isDisplayed()) node.performScrollTo()
        node.assertIsDisplayed().performClick()
    }

    private fun hideKeyboard() {
        instrumentation.runOnMainSync {
            val activity =
                ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<MainActivity>()
                    .single()
            WindowCompat.getInsetsController(activity.window, activity.window.decorView)
                .hide(WindowInsetsCompat.Type.ime())
        }
    }

    private fun waitFor(text: String) {
        ui.waitUntil(10_000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }
}

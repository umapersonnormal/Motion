package com.kinetrace.mocap

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class UiInstrumentedTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test fun homeSettingsLicensesNavigation() {
        rule.waitForIdle()
        rule.onNodeWithText("Novo projeto").assertIsDisplayed()
        rule.onNodeWithText("Importar vídeo").assertIsDisplayed()
        rule.onNodeWithText("Capturar pela câmera").assertIsDisplayed()
        rule.onNodeWithText("Projetos recentes").assertIsDisplayed()
        rule.onNodeWithTag("new_project").performClick()
        rule.onNodeWithText("Origem do vídeo").assertIsDisplayed()
        androidx.test.espresso.Espresso.pressBack() // dismisses the bottom sheet
        rule.waitForIdle()
        rule.onNodeWithTag("settings").performClick()
        rule.onNodeWithText("Aparelho detectado").assertIsDisplayed()
        rule.onNodeWithText("Licenças e créditos").performScrollTo().performClick()
        rule.onNodeWithTag("licenses_text").assertIsDisplayed()
        rule.onNodeWithText("MediaPipe Pose Landmarker", substring = true).assertIsDisplayed()
    }
}

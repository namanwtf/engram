package io.github.namanwtf.engram.ui.onboarding

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.state.OnboardStep
import io.github.namanwtf.engram.ui.state.OnboardingModel
import io.github.namanwtf.engram.ui.theme.Spacing

/** First run, one step at a time. Each step is its own composable; the model remembers where the person is across rotation and folding. */
@Composable
fun OnboardingFlow(model: OnboardingModel) {
    val step by model.step.collectAsStateWithLifecycle()
    AnimatedContent(step, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "onboarding") { s ->
        OnboardingFrame(stepNumber = stepNumber(s)) {
            when (s) {
                OnboardStep.WELCOME -> WelcomeStep(model)
                OnboardStep.PHRASE -> PhraseStep(model)
                OnboardStep.VERIFY -> VerifyStep(model)
                OnboardStep.SOURCES -> SourcesStep(model)
                OnboardStep.INTERRUPTED -> InterruptedStep(model)
                OnboardStep.RESTORE -> RestoreStep(model)
            }
        }
    }
}

private fun stepNumber(s: OnboardStep): Int? = when (s) {
    OnboardStep.WELCOME -> 1
    OnboardStep.PHRASE -> 2
    OnboardStep.VERIFY -> 3
    OnboardStep.SOURCES -> 4
    OnboardStep.INTERRUPTED -> null
    OnboardStep.RESTORE -> null
}

@Composable
private fun OnboardingFrame(stepNumber: Int?, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l, vertical = Spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
            if (stepNumber != null) {
                Text(
                    stringResource(R.string.onboarding_step, stepNumber, 4),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            content()
        }
    }
}

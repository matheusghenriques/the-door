package io.github.matheusghenriques.thedoor.ui.viewmodel

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.matheusghenriques.thedoor.data.AppPreferences
import io.github.matheusghenriques.thedoor.data.ProtectionConfig
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class OnboardingViewModel(private val prefs: AppPreferences) : ViewModel() {

    var currentPage by mutableIntStateOf(0)

    init {
        viewModelScope.launch {
            currentPage = prefs.onboardingPage.first()
            // Categories are persisted on every toggle (see below); restoring
            // them here means an activity recreation — or the OS killing the
            // process while the user is in system settings mid-onboarding —
            // never silently drops the user's choices.
            blockAdultContent = prefs.blockAdultContent.first()
            blockSocial = prefs.blockSocial.first()
            blockGambling = prefs.blockGambling.first()
        }
    }

    var blockAdultContent by mutableStateOf(false)
        private set

    var blockSocial by mutableStateOf(false)
        private set

    var blockGambling by mutableStateOf(false)
        private set

    val canContinue get() = blockAdultContent || blockSocial || blockGambling

    fun toggleAdultContent() {
        blockAdultContent = !blockAdultContent
        viewModelScope.launch { prefs.setBlockAdultContent(blockAdultContent) }
    }

    fun toggleSocial() {
        blockSocial = !blockSocial
        viewModelScope.launch { prefs.setBlockSocial(blockSocial) }
    }

    fun toggleGambling() {
        blockGambling = !blockGambling
        viewModelScope.launch { prefs.setBlockGambling(blockGambling) }
    }

    fun nextPage() {
        if (currentPage < 3) {
            currentPage++
            viewModelScope.launch { prefs.saveOnboardingPage(currentPage) }
        }
    }

    fun previousPage() {
        if (currentPage > 0) {
            currentPage--
            viewModelScope.launch { prefs.saveOnboardingPage(currentPage) }
        }
    }

    fun finish(protectionConfig: ProtectionConfig, onDone: () -> Unit) {
        viewModelScope.launch {
            prefs.finishOnboarding(blockAdultContent, blockSocial, blockGambling, protectionConfig)
            onDone()
        }
    }
}

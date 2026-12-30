package com.nucdroid.app.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.nucdroid.app.AppContainer

class NucDroidViewModelFactory(private val container: AppContainer) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        val viewModel: ViewModel = when {
            modelClass.isAssignableFrom(HomeViewModel::class.java) -> HomeViewModel(container)
            modelClass.isAssignableFrom(ResultsViewModel::class.java) -> ResultsViewModel(container)
            modelClass.isAssignableFrom(HistoryViewModel::class.java) -> HistoryViewModel(container)
            modelClass.isAssignableFrom(TemplatesViewModel::class.java) -> TemplatesViewModel(container)
            modelClass.isAssignableFrom(SettingsViewModel::class.java) -> SettingsViewModel(container)
            else -> throw IllegalArgumentException("ViewModel tidak dikenal: ${modelClass.name}")
        }
        return viewModel as T
    }
}

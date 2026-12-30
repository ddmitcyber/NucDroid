package com.nucdroid.app.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nucdroid.app.AppContainer
import com.nucdroid.app.nuclei.NucleiPaths
import com.nucdroid.app.nuclei.TemplateCategory
import com.nucdroid.app.nuclei.TemplateFile
import com.nucdroid.app.nuclei.UpdateProgress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class TemplatesUiState(
    val templateDir: String = "",
    val categories: List<TemplateCategory> = emptyList(),
    val totalTemplates: Int = 0,
    val update: UpdateProgress = UpdateProgress(),
    val log: List<String> = emptyList(),
    val selectedCategory: TemplateCategory? = null,
    val files: List<TemplateFile> = emptyList(),
    val loadingFiles: Boolean = false,
    val selectedFile: TemplateFile? = null,
    val fileContent: String? = null,
    val loadingFile: Boolean = false
)

class TemplatesViewModel(private val container: AppContainer) : ViewModel() {

    private val _ui = MutableStateFlow(TemplatesUiState())
    val ui: StateFlow<TemplatesUiState> = _ui.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            val templateDir = container.nucleiManager.templatesDir.absolutePath
            val (categories, total) = withContext(Dispatchers.IO) {
                NucleiPaths.migrateLegacy(container.appContext)
                val cats = container.nucleiManager.listTemplateCategories()
                cats to container.nucleiManager.countTemplates()
            }
            _ui.update {
                it.copy(templateDir = templateDir, categories = categories, totalTemplates = total)
            }
        }
    }

    fun deleteTemplates() {
        if (_ui.value.update.active) return
        _ui.update {
            it.copy(
                update = UpdateProgress(true, -1, "Menghapus template..."),
                log = emptyList()
            )
        }
        viewModelScope.launch {
            val deleted = withContext(Dispatchers.IO) { container.nucleiManager.deleteTemplates() }
            val (categories, total) = withContext(Dispatchers.IO) {
                val cats = container.nucleiManager.listTemplateCategories()
                cats to container.nucleiManager.countTemplates()
            }
            _ui.update {
                it.copy(
                    categories = categories,
                    totalTemplates = total,
                    selectedCategory = null,
                    files = emptyList(),
                    selectedFile = null,
                    fileContent = null,
                    update = if (deleted) {
                        UpdateProgress(false, 0, "Template dihapus. Tekan Download / Update Template untuk mengunduh ulang.")
                    } else {
                        UpdateProgress(false, 0, "Gagal menghapus template.", "Folder template tidak dapat dihapus.")
                    }
                )
            }
        }
    }

    fun updateTemplates() {
        if (_ui.value.update.active) return
        _ui.update {
            it.copy(
                update = UpdateProgress(true, -1, "Memperbarui templates Nuclei..."),
                log = emptyList()
            )
        }
        viewModelScope.launch {
            val exit = withContext(Dispatchers.IO) {
                container.nucleiManager.updateTemplates({ line ->
                    if (line.isNotBlank()) {
                        _ui.update { state ->
                            state.copy(
                                update = UpdateProgress(true, -1, line.take(140)),
                                log = (state.log + line).takeLast(100)
                            )
                        }
                    }
                }, container.settingsStore.settings.value.nuclei.useLocalDns)
            }
            val categories = withContext(Dispatchers.IO) {
                container.nucleiManager.listTemplateCategories()
            }
            val total = withContext(Dispatchers.IO) { container.nucleiManager.countTemplates() }
            if (exit == 0) {
                _ui.update {
                    it.copy(
                        categories = categories,
                        totalTemplates = total,
                        update = UpdateProgress(
                            false,
                            100,
                            "Templates diperbarui. $total template tersedia."
                        )
                    )
                }
            } else {
                _ui.update {
                    it.copy(
                        categories = categories,
                        totalTemplates = total,
                        update = UpdateProgress(
                            false,
                            0,
                            "Update templates gagal.",
                            "Nuclei keluar dengan kode $exit. Periksa koneksi internet."
                        )
                    )
                }
            }
        }
    }

    fun openCategory(category: TemplateCategory) {
        _ui.update {
            it.copy(
                selectedCategory = category,
                files = emptyList(),
                loadingFiles = true,
                selectedFile = null,
                fileContent = null
            )
        }
        viewModelScope.launch {
            val files = withContext(Dispatchers.IO) {
                container.nucleiManager.listTemplateFiles(category.path)
            }
            if (_ui.value.selectedCategory?.path == category.path) {
                _ui.update { it.copy(files = files, loadingFiles = false) }
            }
        }
    }

    fun closeCategory() {
        _ui.update {
            it.copy(
                selectedCategory = null,
                files = emptyList(),
                loadingFiles = false,
                selectedFile = null,
                fileContent = null,
                loadingFile = false
            )
        }
    }

    fun openFile(file: TemplateFile) {
        _ui.update {
            it.copy(selectedFile = file, fileContent = null, loadingFile = true)
        }
        viewModelScope.launch {
            val content = withContext(Dispatchers.IO) {
                container.nucleiManager.readTemplate(file.relativePath)
            }
            if (_ui.value.selectedFile?.relativePath == file.relativePath) {
                _ui.update {
                    it.copy(
                        fileContent = content ?: "Template tidak dapat dibaca.",
                        loadingFile = false
                    )
                }
            }
        }
    }

    fun closeFile() {
        _ui.update { it.copy(selectedFile = null, fileContent = null, loadingFile = false) }
    }
}

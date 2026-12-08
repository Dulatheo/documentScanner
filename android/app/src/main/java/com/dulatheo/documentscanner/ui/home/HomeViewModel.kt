package com.dulatheo.documentscanner.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dulatheo.documentscanner.data.DocumentRepository
import com.dulatheo.documentscanner.data.model.DocumentWithDetails
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class HomeViewModel(private val repository: DocumentRepository) : ViewModel() {

    private val query = MutableStateFlow("")
    val searchQuery: StateFlow<String> = query

    /** Number of saved documents, independent of the search filter — what the
     * header's count/free-limit line and the empty state go by. */
    val totalCount: StateFlow<Int> =
        repository.observeDocuments().map { it.size }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val documents: StateFlow<List<DocumentWithDetails>> =
        combine(repository.observeDocuments(), query) { docs, q ->
            if (q.isBlank()) docs
            else docs.filter { it.document.name.contains(q, ignoreCase = true) }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun onQueryChange(newQuery: String) {
        query.value = newQuery
    }

    /** Deletes a saved document (DESIGN_SPEC §4.1 "delete a saved
     * document") — image files and the DB rows alike, via
     * [DocumentRepository.deleteDocument]. */
    fun deleteDocument(document: DocumentWithDetails) {
        viewModelScope.launch {
            repository.deleteDocument(document.document)
        }
    }

    /** Renames a saved document in place (DESIGN_SPEC §4.1 "rename a saved
     * document"), via [DocumentRepository.renameDocument]. */
    fun renameDocument(document: DocumentWithDetails, newName: String) {
        viewModelScope.launch {
            repository.renameDocument(document.document, newName)
        }
    }
}

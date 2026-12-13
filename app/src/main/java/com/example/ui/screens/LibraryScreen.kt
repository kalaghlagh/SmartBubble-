package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.model.DocumentEntity
import com.example.ui.SmartBubbleViewModel
import com.example.ui.components.FilterChipRow
import com.example.ui.components.FilterOption
import java.text.SimpleDateFormat
import java.util.*

@OptIn(ExperimentalMaterial3Api::class)
/**
 * The Library destination: documents, and the reusable templates (formerly My Templates, same
 * records and files). The templates shown here are the ones Reformatting, Thesis Builder and Agent
 * Chat use; they are added, previewed and managed here.
 */
@Composable
fun LibraryHome(viewModel: SmartBubbleViewModel, modifier: Modifier = Modifier) {
    val templatesTab by viewModel.libraryShowsTemplates.collectAsState()
    var subjects by rememberSaveable { mutableStateOf(false) }
    val requested by viewModel.openSubjectLibrary.collectAsState()
    LaunchedEffect(requested) {
        if (requested) {
            subjects = true
            viewModel.openSubjectLibrary.value = false
        }
    }
    val current = if (subjects) 2 else if (templatesTab) 1 else 0
    LibraryOcr(viewModel)
    Column(modifier.fillMaxSize()) {
        androidx.compose.material3.TabRow(selectedTabIndex = current, modifier = Modifier.testTag("library_tabs")) {
            androidx.compose.material3.Tab(
                selected = current == 0, onClick = { subjects = false; viewModel.showLibraryTemplates(false) },
                text = { Text(stringResource(R.string.library_tab_documents), maxLines = 2) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("library_tab_documents")
            )
            androidx.compose.material3.Tab(
                selected = current == 1, onClick = { subjects = false; viewModel.showLibraryTemplates(true) },
                text = { Text(stringResource(R.string.library_tab_templates), maxLines = 2) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("library_tab_templates")
            )
            Tab(selected = subjects, onClick = { subjects = true },
                text = { Text(stringResource(R.string.ac_subjects)) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("library_tab_subjects"))
        }
        if (subjects) com.example.academic.Subjects(viewModel)
        else if (templatesTab) TemplatesScreen(viewModel = viewModel, modifier = Modifier.weight(1f), inLibrary = true)
        else LibraryScreen(viewModel = viewModel, modifier = Modifier.weight(1f))
    }
}

@Composable
fun LibraryScreen(
    viewModel: SmartBubbleViewModel,
    modifier: Modifier = Modifier
) {
    val documents by viewModel.allDocuments.collectAsState()
    // Import files from the phone (system file picker: no storage permission needed).
    val importing by viewModel.importing.collectAsState()
    val importResults by viewModel.importResults.collectAsState()
    val importLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> viewModel.importFilesToLibrary(uris) }
    importResults?.let { ImportResultsDialog(it, onDismiss = viewModel::dismissImportResults) }
    var selectedFilter by rememberSaveable { mutableStateOf(LibraryFilter.ALL.key) }
    var searchQuery by remember { mutableStateOf("") }
    var showSearchBar by remember { mutableStateOf(false) }

    // Rename dialog state
    var docToRename by remember { mutableStateOf<DocumentEntity?>(null) }
    var renameInput by remember { mutableStateOf("") }

    val filteredDocs = documents.filter { doc ->
        val matchesType = LibraryFilter.fromKey(selectedFilter).matches(doc.fileType)
        val matchesSearch = doc.title.contains(searchQuery, ignoreCase = true) ||
                doc.summary.contains(searchQuery, ignoreCase = true)
        matchesType && matchesSearch
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Top Header matching mockup
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp
        ) {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFF1D52D8)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Folder,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = stringResource(R.string.library_title),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (importing) CircularProgressIndicator(Modifier.size(20.dp).testTag("library_importing"), strokeWidth = 2.dp)
                        IconButton(
                            onClick = { importLauncher.launch(IMPORT_MIME_TYPES) },
                            enabled = !importing,
                            modifier = Modifier.testTag("library_import")
                        ) {
                            Icon(
                                imageVector = Icons.Default.UploadFile,
                                contentDescription = stringResource(R.string.library_import_from_phone),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        IconButton(
                            onClick = { showSearchBar = !showSearchBar },
                            modifier = Modifier.testTag("library_search_toggle")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Search,
                                contentDescription = stringResource(R.string.action_search),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        IconButton(
                            onClick = { /* More options */ },
                            modifier = Modifier.testTag("library_more_options")
                        ) {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = stringResource(R.string.action_more_options),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                if (showSearchBar) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text(stringResource(R.string.search_placeholder)) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                            .testTag("library_search_field"),
                        singleLine = true,
                        leadingIcon = {
                            Icon(imageVector = Icons.Default.Search, contentDescription = null)
                        },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(imageVector = Icons.Default.Clear, contentDescription = stringResource(R.string.action_clear))
                                }
                            }
                        }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Category chips: one horizontally scrollable row. Each chip is as wide as its label (one
        // line, never squeezed), so long translations scroll instead of wrapping letter by letter.
        // LazyRow follows the layout direction, so the row starts on the right in Arabic.
        LibraryCategoryRow(
            selectedKey = selectedFilter,
            onSelect = { selectedFilter = it }
        )
        Spacer(modifier = Modifier.height(10.dp))

        // Thesis projects (opened in the Thesis Builder; their exports are listed below as documents).
        val thesisProjects by viewModel.thesis.projects.collectAsState()
        if (thesisProjects.isNotEmpty() && searchQuery.isBlank()) {
            Text(
                text = stringResource(R.string.thesis_projects),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
            androidx.compose.foundation.lazy.LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.testTag("library_thesis_row")
            ) {
                items(thesisProjects.size, key = { thesisProjects[it].id }) { i ->
                    val p = thesisProjects[i]
                    val exports = documents.count { it.projectId == p.id }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        tonalElevation = 2.dp,
                        modifier = Modifier
                            .width(220.dp)
                            .clickable { viewModel.openThesisFromLibrary(p.id) }
                            .testTag("library_thesis_${p.id}")
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Text(
                                p.title,
                                style = MaterialTheme.typography.titleSmall.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Content),
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                stringResource(R.string.thesis_library_exports, exports),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))

        // Document List
        if (filteredDocs.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Default.FolderOpen,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.size(64.dp)
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = stringResource(R.string.library_empty_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.library_empty_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 13.sp
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(filteredDocs, key = { it.id }) { doc ->
                    LibraryDocumentItem(
                        doc = doc,
                        onOpen = { viewModel.openDocument(doc) },
                        onShare = { viewModel.shareDocument(doc) },
                        onExportPdf = { viewModel.exportDocumentAsPdf(doc) },
                        onExtractText = { viewModel.extractLibraryDocument(doc) },
                        onRename = {
                            docToRename = doc
                            renameInput = doc.title
                        },
                        onDelete = { viewModel.deleteDocument(doc) }
                    )
                }
            }
        }
    }

    // Rename dialog
    docToRename?.let { doc ->
        AlertDialog(
            onDismissRequest = { docToRename = null },
            title = { Text(stringResource(R.string.file_rename)) },
            text = {
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it },
                    label = { Text(stringResource(R.string.library_file_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val newTitle = renameInput.trim()
                        if (newTitle.isNotBlank()) {
                            viewModel.renameDocument(doc, newTitle)
                        }
                        docToRename = null
                    }
                ) {
                    Text(stringResource(R.string.action_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { docToRename = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}

@Composable
fun LibraryDocumentItem(
    doc: DocumentEntity,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onExportPdf: () -> Unit,
    onExtractText: () -> Unit = {},
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    val formattedDate = remember(doc.createdAt) {
        val sdf = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())
        sdf.format(Date(doc.createdAt))
    }

    val badgeColor = when (doc.fileType.uppercase()) {
        "DOCX" -> Color(0xFF1D52D8)
        "PPTX" -> Color(0xFFE05D26)
        "XLSX" -> Color(0xFF107C41)
        else -> Color(0xFFD83B01)
    }

    val badgeLetter = when (doc.fileType.uppercase()) {
        "DOCX" -> "W"
        "PPTX" -> "P"
        "XLSX" -> "X"
        else -> "PDF"
    }

    val sizeFormatted = remember(doc.fileSize) {
        if (doc.fileSize >= 1024 * 1024) {
            String.format(Locale.US, "%.1f MB", doc.fileSize / (1024.0 * 1024.0))
        } else {
            "${doc.fileSize / 1024} KB"
        }
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .testTag("library_doc_${doc.id}"),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Square Badge Icon matching mockup
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(badgeColor),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = badgeLetter,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp
                )
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = doc.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = "$formattedDate • $sizeFormatted",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Direct Share Button matching mockup
            IconButton(
                onClick = onShare,
                modifier = Modifier.testTag("share_doc_${doc.id}")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Share,
                    contentDescription = stringResource(R.string.file_share),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // 3-dots Menu
            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.testTag("menu_doc_${doc.id}")
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = stringResource(R.string.action_more_options),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.file_open)) },
                        leadingIcon = { Icon(Icons.Default.Launch, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onOpen()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.file_share)) },
                        leadingIcon = { Icon(Icons.Default.Share, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onShare()
                        }
                    )
                    if (doc.fileType != "PDF") {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.chat_export_pdf)) },
                            leadingIcon = { Icon(Icons.Default.PictureAsPdf, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onExportPdf()
                            }
                        )
                    }
                    if (doc.fileType.equals("PDF", ignoreCase = true)) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.library_extract_text)) },
                            leadingIcon = { Icon(Icons.Default.Description, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onExtractText()
                            }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.file_rename)) },
                        leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onRename()
                        }
                    )
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.file_delete), color = MaterialTheme.colorScheme.error) },
                        leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                        onClick = {
                            menuExpanded = false
                            onDelete()
                        }
                    )
                }
            }
        }
    }
}

/** Library categories. [key] is saved in UI state; it is not shown to the user. */
enum class LibraryFilter(val key: String, val labelRes: Int) {
    ALL("All", R.string.filter_all),
    DOCUMENTS("Documents", R.string.filter_documents),
    PRESENTATIONS("Presentations", R.string.filter_presentations),
    SPREADSHEETS("Spreadsheets", R.string.filter_spreadsheets);

    fun matches(fileType: String): Boolean = when (this) {
        ALL -> true
        DOCUMENTS -> fileType.equals("DOCX", ignoreCase = true)
        PRESENTATIONS -> fileType.equals("PPTX", ignoreCase = true)
        SPREADSHEETS -> fileType.equals("XLSX", ignoreCase = true)
    }

    companion object {
        fun fromKey(key: String): LibraryFilter = entries.firstOrNull { it.key == key } ?: ALL
    }
}

@Composable
fun LibraryCategoryRow(
    selectedKey: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    FilterChipRow(
        options = LibraryFilter.entries.map { FilterOption(it.key, stringResource(it.labelRes)) },
        selectedKey = selectedKey,
        onSelect = onSelect,
        testTagPrefix = "library_filter_",
        rowDescription = stringResource(R.string.library_categories),
        modifier = modifier
    )
}

@Composable
private fun LibraryOcr(vm: SmartBubbleViewModel) {
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments(), vm::processScannedPages)
    if (vm.isScanning.collectAsState().value) {
        AlertDialog(onDismissRequest = {}, confirmButton = { CircularProgressIndicator() },
            text = { Text(vm.scanProgress.collectAsState().value.orEmpty()) })
    }
    vm.scannedReviewState.collectAsState().value?.let {
        com.example.ui.components.OcrReviewDialog(
            it, vm.allTemplates.collectAsState().value, vm::updateScannedDocumentTitle, vm::updateScannedPageText,
            vm::setActiveScanPageIndex, vm::removeScannedPage, { picker.launch(arrayOf("image/*")) },
            vm::setSelectedScanTemplate, vm::generateDocxFromScannedDocument, vm::dismissScanReview,
            vm.ocrLanguage.collectAsState().value, vm::changeOcrLanguage,
            if (vm.intelligenceMode.collectAsState().value == com.example.academic.IntelligenceMode.OFFLINE) ""
            else vm.defaultProvider.collectAsState().value,
            vm::enhanceScannedTextWithAi, onRetryPage = vm::retryScannedPage)
    }
}

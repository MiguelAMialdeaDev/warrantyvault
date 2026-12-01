package com.miguelcode.warrantyvault.feature.detail

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.miguelcode.warrantyvault.feature.detail.R
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.miguelcode.warrantyvault.ui.common.ConfirmDeleteDialog
import com.miguelcode.warrantyvault.feature.detail.components.InfoCard
import com.miguelcode.warrantyvault.feature.detail.components.TrackingSection
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import com.miguelcode.warrantyvault.feature.detail.components.StatusSection
import com.miguelcode.warrantyvault.feature.detail.components.WarrantyHero
import com.miguelcode.warrantyvault.feature.detail.components.ReceiptPhotoViewer
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(
    warrantyId: Long,
    onNavigateBack: () -> Unit,
    onNavigateToEdit: (Long) -> Unit,
    onNavigateToPremium: () -> Unit,
    viewModel: DetailViewModel = koinViewModel { parametersOf(warrantyId) }
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val isPremium by viewModel.isPremium.collectAsStateWithLifecycle()
    val pdfLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri -> uri?.let { viewModel.exportPdf(it.toString()) } }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var viewerPhoto by remember { mutableStateOf<java.io.File?>(null) }

    LaunchedEffect(state.isDeleted) {
        if (state.isDeleted) onNavigateBack()
    }

    if (showDeleteDialog && state.warranty != null) {
        ConfirmDeleteDialog(
            productName = state.warranty!!.productName,
            onConfirm = {
                showDeleteDialog = false
                viewModel.onDelete()
            },
            onDismiss = { showDeleteDialog = false }
        )
    }

    val snackbarHostState = remember { SnackbarHostState() }
    val trackingText = when (state.trackingMessage) {
        TrackingMessage.Archived -> stringResource(R.string.detail_tracking_archived_done)
        TrackingMessage.LimitReached -> stringResource(R.string.detail_tracking_limit)
        TrackingMessage.PdfSaved -> stringResource(R.string.detail_pdf_saved)
        TrackingMessage.Failed -> stringResource(R.string.detail_error_generic)
        null -> null
    }
    LaunchedEffect(trackingText) {
        val text = trackingText ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(text)
        viewModel.onTrackingMessageShown()
    }

    viewerPhoto?.let { photo ->
        ReceiptPhotoViewer(
            photo = photo,
            productName = state.warranty?.productName.orEmpty(),
            onDismiss = { viewerPhoto = null }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = state.warranty?.productName ?: "",
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.detail_back))
                    }
                },
                actions = {
                    state.warranty?.let { warranty ->
                        IconButton(onClick = { onNavigateToEdit(warranty.id) }) {
                            Icon(
                                Icons.Outlined.Edit,
                                contentDescription = stringResource(R.string.detail_action_edit),
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        IconButton(onClick = { showDeleteDialog = true }) {
                            Icon(
                                Icons.Outlined.Delete,
                                contentDescription = stringResource(R.string.detail_action_delete),
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        when {
            state.isLoading -> {
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            state.error != null -> {
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                    // Nunca el mensaje de la excepción: puede llevar SQL o rutas internas.
                    Text(stringResource(R.string.detail_error_generic), color = MaterialTheme.colorScheme.error)
                }
            }
            state.warranty != null -> {
                val warranty = state.warranty!!
                // Column + verticalScroll en lugar de LazyColumn: la pantalla tiene
                // pocas secciones fijas y así garantizamos scroll completo cuando las
                // notas son largas (el LazyColumn con un único item gigante no siempre
                // mide bien la altura). El Spacer final + navigationBarsPadding evita
                // que la última línea quede tapada por la barra de navegación.
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .verticalScroll(rememberScrollState())
                ) {
                    WarrantyHero(
                        category = warranty.category,
                        photoPath = warranty.receiptPhotoPath,
                        onPhotoClick = { viewerPhoto = it }
                    )
                    StatusSection(
                        warranty = warranty,
                        modifier = Modifier.offset(y = (-24).dp)
                    )
                    InfoCard(warranty = warranty)
                    TrackingSection(
                        warranty = warranty,
                        enabled = !state.isUpdatingTracking,
                        onChange = viewModel::onTrackingChange
                    )
                    OutlinedButton(
                        onClick = {
                            if (isPremium) pdfLauncher.launch(pdfFileName(warranty.productName))
                            else onNavigateToPremium()
                        },
                        enabled = !state.isExportingPdf,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        Icon(Icons.Outlined.PictureAsPdf, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(if (isPremium) R.string.detail_pdf else R.string.detail_pdf_premium))
                    }
                    Spacer(
                        modifier = Modifier
                            .height(32.dp)
                            .navigationBarsPadding()
                    )
                }
            }
            // Sin esta rama, un id inexistente dejaba la pantalla vacía: ni título, ni
            // mensaje, ni acciones, y solo se salía con el botón atrás.
            else -> {
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                    Text(
                        text = stringResource(R.string.detail_not_found),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/** "Lavadora Samsung" -> "lavadora-samsung.pdf"; sin caracteres que un proveedor rechace. */
private fun pdfFileName(productName: String): String =
    productName.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), "-").trim('-').ifEmpty { "warrantyvault" } + ".pdf"

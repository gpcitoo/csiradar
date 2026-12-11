package com.example.csiradar

import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EditLocationAlt
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RadarScreen(
    listener: UdpRadarListener,
    modifier: Modifier = Modifier,
) {
    val state by listener.state.collectAsState()
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showLogPreviewDialog by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Radar,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "CSI Radar",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { listener.setListening(!state.isListening) }) {
                        Icon(
                            imageVector = if (state.isListening) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = if (state.isListening) "Pausar escucha" else "Reanudar escucha"
                        )
                    }
                    IconButton(onClick = { showSettingsSheet = true }) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = "Configuración"
                        )
                    }
                }
            )
        },
        floatingActionButton = {
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SmallFloatingActionButton(
                    onClick = { listener.toggleEditPositions() },
                    containerColor = if (state.editPositionsMode) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer
                    }
                ) {
                    Icon(
                        imageVector = Icons.Default.EditLocationAlt,
                        contentDescription = "Editar posiciones en mapa"
                    )
                }
                FloatingActionButton(
                    onClick = { showSettingsSheet = true }
                ) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = "Abrir controles y ajustes"
                    )
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            StatusBanner(state = state)

            RadarMapCanvas(
                state = state,
                onTapNormalized = { pos ->
                    if (state.editPositionsMode) {
                        listener.moveNearestAnchorTo(pos)
                    }
                },
                onDragNormalized = { pos ->
                    if (state.editPositionsMode) {
                        listener.moveNearestAnchorTo(pos)
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
            )

            if (state.isCalibratingEmptyRoom) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Calibrando sala vacía... ${(state.calibrationProgress * 100).toInt()}%",
                        style = MaterialTheme.typography.labelMedium
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    LinearProgressIndicator(
                        progress = { state.calibrationProgress },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            state.lastError?.let { err ->
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = err,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
        }

        if (showSettingsSheet) {
            ModalBottomSheet(
                onDismissRequest = { showSettingsSheet = false },
                sheetState = sheetState
            ) {
                SettingsSheetContent(
                    state = state,
                    listener = listener,
                    onOpenLogPreview = { showLogPreviewDialog = true },
                    onClose = { showSettingsSheet = false }
                )
            }
        }

        if (showLogPreviewDialog) {
            AlertDialog(
                onDismissRequest = { showLogPreviewDialog = false },
                title = { Text("Vista previa de log") },
                text = {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(280.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        Text(
                            text = listener.getRecentLogPreview(),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                },
                confirmButton = {
                    Button(onClick = { showLogPreviewDialog = false }) {
                        Text("Cerrar")
                    }
                }
            )
        }
    }
}

@Composable
private fun StatusBanner(state: RadarUiState) {
    val activeColor = when {
        state.isCalibratingEmptyRoom -> MaterialTheme.colorScheme.tertiary
        state.activity >= 0.25f -> MaterialTheme.colorScheme.primary
        state.activity >= 0.08f -> MaterialTheme.colorScheme.secondary
        else -> MaterialTheme.colorScheme.outline
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        shape = RoundedCornerShape(14.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(11.dp)
                        .clip(CircleShape)
                        .background(activeColor)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = "Estado",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = state.statusLabel,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = state.activeProfileName ?: state.roomType.label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Act: ${(state.activity * 100).toInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun RadarMapCanvas(
    state: RadarUiState,
    onTapNormalized: (Offset) -> Unit,
    onDragNormalized: (Offset) -> Unit,
    modifier: Modifier = Modifier
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    val roomBorderColor = if (state.editPositionsMode) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outline
    }
    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val tertiaryColor = MaterialTheme.colorScheme.tertiary
    val labelTextColor = MaterialTheme.colorScheme.onSurface
    val labelBadgeColor = MaterialTheme.colorScheme.surfaceContainerHigh

    fun toNormalized(px: Float, py: Float, width: Float, height: Float): Offset {
        val nx = (((px / width) * 2f) - 1f).coerceIn(-0.85f, 0.85f)
        val ny = (((py / height) * 2f) - 1f).coerceIn(-0.85f, 0.85f)
        return Offset(nx, ny)
    }

    fun toPixel(norm: Offset, width: Float, height: Float): Offset {
        val px = ((norm.x + 1f) * 0.5f) * width
        val py = ((norm.y + 1f) * 0.5f) * height
        return Offset(px, py)
    }

    Card(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest
        ),
        border = BorderStroke(
            width = if (state.editPositionsMode) 2.dp else 1.dp,
            color = roomBorderColor
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(state.roomType.aspectRatio)
                .padding(8.dp)
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(state.editPositionsMode, state.roomType) {
                        detectTapGestures { offset ->
                            onTapNormalized(
                                toNormalized(
                                    offset.x,
                                    offset.y,
                                    size.width.toFloat(),
                                    size.height.toFloat()
                                )
                            )
                        }
                    }
                    .pointerInput(state.editPositionsMode, state.roomType) {
                        detectDragGestures { change, _ ->
                            change.consume()
                            onDragNormalized(
                                toNormalized(
                                    change.position.x,
                                    change.position.y,
                                    size.width.toFloat(),
                                    size.height.toFloat()
                                )
                            )
                        }
                    }
            ) {
                val w = size.width
                val h = size.height

                for (i in 1..3) {
                    val frac = i / 4f
                    drawLine(
                        color = gridColor,
                        start = Offset(w * frac, 0f),
                        end = Offset(w * frac, h),
                        strokeWidth = 1.dp.toPx()
                    )
                    drawLine(
                        color = gridColor,
                        start = Offset(0f, h * frac),
                        end = Offset(w, h * frac),
                        strokeWidth = 1.dp.toPx()
                    )
                }

                val center = Offset(w * 0.5f, h * 0.5f)
                val maxR = minOf(w, h) * 0.42f
                listOf(0.33f, 0.66f, 1.0f).forEach { rFrac ->
                    drawCircle(
                        color = gridColor,
                        radius = maxR * rFrac,
                        center = center,
                        style = Stroke(width = 1.dp.toPx())
                    )
                }

                if (state.trailHistory.size >= 2) {
                    val path = Path().apply {
                        val first = toPixel(state.trailHistory.first(), w, h)
                        moveTo(first.x, first.y)
                        state.trailHistory.drop(1).forEach { pt ->
                            val pxPt = toPixel(pt, w, h)
                            lineTo(pxPt.x, pxPt.y)
                        }
                    }
                    drawPath(
                        path = path,
                        color = primaryColor.copy(alpha = 0.45f),
                        style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
                    )
                }

                state.echoes.forEach { echo ->
                    val p = toPixel(echo.pos, w, h)
                    val baseRadius = if (echo.isPrimary) 24.dp.toPx() else 15.dp.toPx()
                    val r = baseRadius * (0.65f + echo.intensity * 0.75f)
                    val color = if (echo.isPrimary) primaryColor else secondaryColor

                    drawCircle(
                        color = color.copy(alpha = (echo.alpha * 0.25f).coerceIn(0.05f, 0.45f)),
                        radius = r * 1.45f,
                        center = p
                    )
                    drawCircle(
                        color = color.copy(alpha = echo.alpha.coerceIn(0.15f, 0.95f)),
                        radius = r,
                        center = p
                    )
                }

                val pRouter = toPixel(state.routerPos, w, h)
                val pN1 = toPixel(state.node1Pos, w, h)
                val pN2 = toPixel(state.node2Pos, w, h)

                drawCircle(color = tertiaryColor, radius = 8.dp.toPx(), center = pRouter)
                drawCircle(color = primaryColor, radius = 9.dp.toPx(), center = pN1)
                drawCircle(color = secondaryColor, radius = 9.dp.toPx(), center = pN2)

                val nativeCanvas = drawContext.canvas.nativeCanvas
                val textPaint = Paint().apply {
                    isAntiAlias = true
                    textSize = 12.sp.toPx()
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    color = AndroidColor.argb(
                        (labelTextColor.alpha * 255).toInt(),
                        (labelTextColor.red * 255).toInt(),
                        (labelTextColor.green * 255).toInt(),
                        (labelTextColor.blue * 255).toInt()
                    )
                }
                val bgPaint = Paint().apply {
                    isAntiAlias = true
                    color = AndroidColor.argb(
                        215,
                        (labelBadgeColor.red * 255).toInt(),
                        (labelBadgeColor.green * 255).toInt(),
                        (labelBadgeColor.blue * 255).toInt()
                    )
                }

                fun drawPointLabel(text: String, anchorPx: Offset, yOffsetDp: Float = -16f) {
                    val textWidth = textPaint.measureText(text)
                    val padX = 6.dp.toPx()
                    val padY = 3.dp.toPx()
                    val textHeight = textPaint.fontMetrics.descent - textPaint.fontMetrics.ascent

                    val rawLeft = (anchorPx.x - textWidth * 0.5f - padX)
                        .coerceIn(4.dp.toPx(), (w - textWidth - padX * 2f - 4.dp.toPx()).coerceAtLeast(4.dp.toPx()))
                    val rawTop = (anchorPx.y + yOffsetDp.dp.toPx() - textHeight - padY)
                        .coerceIn(4.dp.toPx(), (h - textHeight - padY * 2f - 4.dp.toPx()).coerceAtLeast(4.dp.toPx()))

                    nativeCanvas.drawRoundRect(
                        rawLeft,
                        rawTop,
                        rawLeft + textWidth + padX * 2f,
                        rawTop + textHeight + padY * 2f,
                        6.dp.toPx(),
                        6.dp.toPx(),
                        bgPaint
                    )
                    nativeCanvas.drawText(
                        text,
                        rawLeft + padX,
                        rawTop + padY - textPaint.fontMetrics.ascent,
                        textPaint
                    )
                }

                drawPointLabel("Router", pRouter, yOffsetDp = 24f)
                drawPointLabel("Node 1", pN1, yOffsetDp = -12f)
                drawPointLabel("Node 2", pN2, yOffsetDp = -12f)

                state.echoes.forEach { echo ->
                    val p = toPixel(echo.pos, w, h)
                    val tag = when (echo.id) {
                        "primary" -> "Objetivo (${(echo.intensity * 100).toInt()}%)"
                        "echo_n1" -> "Eco N1"
                        "echo_n2" -> "Eco N2"
                        "echo_cross" -> "Cruce"
                        else -> echo.id
                    }
                    drawPointLabel(tag, p, yOffsetDp = -18f)
                }
            }

            if (state.editPositionsMode) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                ) {
                    Text(
                        text = "Modo edición: toca o arrastra para mover el ancla más cercana",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsSheetContent(
    state: RadarUiState,
    listener: UdpRadarListener,
    onOpenLogPreview: () -> Unit,
    onClose: () -> Unit
) {
    var profileNameInput by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Configuración y controles",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
            OutlinedButton(onClick = onClose) {
                Text("Listo")
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Editar posiciones de nodos/router en el mapa")
            Switch(
                checked = state.editPositionsMode,
                onCheckedChange = { listener.toggleEditPositions() }
            )
        }

        HorizontalDivider()

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Sensibilidad: ${"%.2f".format(state.sensitivity)}x",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium
            )
            Slider(
                value = state.sensitivity,
                onValueChange = { listener.setSensitivity(it) },
                valueRange = 0.3f..2.5f
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("IA adaptativa en línea")
                Switch(
                    checked = state.adaptiveAiEnabled,
                    onCheckedChange = { listener.setAdaptiveAiEnabled(it) }
                )
            }

            Text(
                text = "Objetivo de aprendizaje (Muestras: ${state.learnedSamplesCount})",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                LearningTarget.entries.forEach { target ->
                    FilterChip(
                        selected = state.activeLearningTarget == target,
                        onClick = { listener.setLearningTarget(target) },
                        label = { Text(target.label) }
                    )
                }
            }

            Text(
                text = "Ganancias: N1=${"%.2f".format(state.learnedGainN1)} | N2=${"%.2f".format(state.learnedGainN2)} · Ruido: N1=${"%.2f".format(state.emptyRoomNoiseN1)} | N2=${"%.2f".format(state.emptyRoomNoiseN2)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        HorizontalDivider()

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "Perfiles guardados",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = profileNameInput,
                    onValueChange = { profileNameInput = it },
                    label = { Text("Nombre del perfil") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = {
                        if (listener.saveCurrentStateAsProfile(profileNameInput)) {
                            profileNameInput = ""
                        }
                    }
                ) {
                    Text("Guardar")
                }
            }

            if (state.savedProfiles.isEmpty()) {
                Text(
                    text = "Aún no hay perfiles guardados.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                state.savedProfiles.forEach { profile ->
                    val isActive = state.activeProfileName.equals(profile.name, ignoreCase = true)
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = if (isActive) {
                                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerLow
                            }
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = profile.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "G1=${"%.2f".format(profile.learnedGainN1)} · G2=${"%.2f".format(profile.learnedGainN2)} · Muestras=${profile.learnedSamplesCount}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(onClick = { listener.applySavedProfile(profile) }) {
                                    Text("Usar")
                                }
                                OutlinedButton(onClick = { listener.deleteSavedProfile(profile.name) }) {
                                    Text("Borrar")
                                }
                            }
                        }
                    }
                }
            }
        }

        HorizontalDivider()

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "Calibración y registro",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = { listener.startEmptyRoomCalibration() },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Calibrar vacío")
                }
                OutlinedButton(
                    onClick = { listener.clearRoomCalibration() },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Limpiar calib.")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = { listener.toggleSessionLogging() },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.FiberManualRecord,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (state.isLoggingSession) "Detener log" else "Grabar log")
                }
                OutlinedButton(
                    onClick = onOpenLogPreview,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Ver log")
                }
            }

            state.logFilePath?.let { path ->
                Text(
                    text = "Archivo: $path",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}

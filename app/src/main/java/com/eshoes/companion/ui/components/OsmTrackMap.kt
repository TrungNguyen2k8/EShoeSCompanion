package com.eshoes.companion.ui.components

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.view.MotionEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ClearAll
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.eshoes.companion.model.GpsPoint
import com.eshoes.companion.ui.theme.CrimsonRed
import com.eshoes.companion.ui.theme.ElectricCyan
import com.eshoes.companion.ui.theme.NeonGreen
import com.eshoes.companion.ui.theme.ObsidianBg
import com.eshoes.companion.ui.theme.SurfaceCardBorder
import com.eshoes.companion.ui.theme.SurfaceDark
import com.eshoes.companion.ui.theme.TextPrimary
import com.eshoes.companion.ui.theme.TextSecondary
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.util.Locale
import kotlin.math.hypot

private const val DEFAULT_MAP_ZOOM = 17.5
private const val FALLBACK_LAT = 37.4275
private const val FALLBACK_LON = -122.1697

private class MapTrackOverlays(
    val trackCasingPolyline: Polyline,
    val trackPolyline: Polyline,
    val currentLocationMarker: Marker
)

@SuppressLint("ClickableViewAccessibility")
@Composable
fun OsmTrackMap(
    filteredTrack: List<GpsPoint>,
    latestFilteredPoint: GpsPoint?,
    isUsingSimulatedLocation: Boolean,
    isSosActive: Boolean,
    onClearTracks: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isInspection = LocalInspectionMode.current
    var autoFollow by remember { mutableStateOf(true) }

    val mapShape = RoundedCornerShape(16.dp)
    val frameBorderColor = if (isSosActive) CrimsonRed.copy(alpha = 0.85f) else SurfaceCardBorder

    Box(
        modifier = modifier
            .clip(mapShape)
            .background(SurfaceDark)
            .border(
                width = if (isSosActive) 1.5.dp else 1.dp,
                color = frameBorderColor,
                shape = mapShape
            )
    ) {
        if (isInspection) {
            OsmPreviewCanvas(modifier = Modifier.fillMaxSize())
        } else {
            val context = LocalContext.current
            val lifecycleOwner = LocalLifecycleOwner.current

            val mapView = remember(context) {
                MapView(context).apply {
                    setTileSource(TileSourceFactory.MAPNIK)
                    setMultiTouchControls(true)
                    zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
                    minZoomLevel = 4.0
                    maxZoomLevel = 20.5
                    controller.setZoom(DEFAULT_MAP_ZOOM)
                    controller.setCenter(
                        GeoPoint(
                            latestFilteredPoint?.latitude ?: FALLBACK_LAT,
                            latestFilteredPoint?.longitude ?: FALLBACK_LON
                        )
                    )
                }
            }

            val overlaysHolder = remember(mapView) {
                val trackCasingPolyline = Polyline(mapView).apply {
                    outlinePaint.color = AndroidColor.argb(150, 11, 15, 20)
                    outlinePaint.strokeWidth = 13f
                    outlinePaint.style = Paint.Style.STROKE
                    outlinePaint.strokeCap = Paint.Cap.ROUND
                    outlinePaint.strokeJoin = Paint.Join.ROUND
                    outlinePaint.isAntiAlias = true
                    infoWindow = null
                }

                val trackPolyline = Polyline(mapView).apply {
                    outlinePaint.color = AndroidColor.rgb(0, 230, 118)
                    outlinePaint.strokeWidth = 9f
                    outlinePaint.style = Paint.Style.STROKE
                    outlinePaint.strokeCap = Paint.Cap.ROUND
                    outlinePaint.strokeJoin = Paint.Join.ROUND
                    outlinePaint.isAntiAlias = true
                    infoWindow = null
                }

                val currentLocationMarker = Marker(mapView).apply {
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    icon = createCircleDotDrawable(
                        context = context,
                        sizeDp = 24f,
                        fillColor = AndroidColor.rgb(0, 230, 118),
                        haloColor = AndroidColor.argb(110, 0, 230, 118),
                        ringColor = AndroidColor.rgb(11, 15, 20)
                    )
                    infoWindow = null
                    isEnabled = false
                }

                mapView.overlays.clear()
                mapView.overlays.add(trackCasingPolyline)
                mapView.overlays.add(trackPolyline)
                mapView.overlays.add(currentLocationMarker)

                MapTrackOverlays(
                    trackCasingPolyline = trackCasingPolyline,
                    trackPolyline = trackPolyline,
                    currentLocationMarker = currentLocationMarker
                )
            }

            // Detect manual map drag so user can pan freely without fighting auto-follow
            DisposableEffect(mapView) {
                var downX = 0f
                var downY = 0f
                mapView.setOnTouchListener { _, event ->
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            downX = event.x
                            downY = event.y
                        }
                        MotionEvent.ACTION_MOVE -> {
                            if (hypot(event.x - downX, event.y - downY) > 24f) {
                                autoFollow = false
                            }
                        }
                    }
                    false
                }
                onDispose {
                    mapView.setOnTouchListener(null)
                }
            }

            // Proper OSMDroid lifecycle forwarding
            DisposableEffect(lifecycleOwner, mapView) {
                val observer = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_RESUME -> mapView.onResume()
                        Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                        else -> Unit
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose {
                    lifecycleOwner.lifecycle.removeObserver(observer)
                    mapView.onPause()
                    mapView.onDetach()
                }
            }

            var hasInitialCentered by remember { mutableStateOf(false) }
            var lastAnimatedPoint by remember { mutableStateOf<GpsPoint?>(null) }

            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { mapView },
                update = { view ->
                    val geoPoints = filteredTrack.map { GeoPoint(it.latitude, it.longitude) }

                    overlaysHolder.trackCasingPolyline.setPoints(geoPoints)
                    overlaysHolder.trackPolyline.setPoints(geoPoints)

                    if (latestFilteredPoint != null) {
                        overlaysHolder.currentLocationMarker.position = GeoPoint(
                            latestFilteredPoint.latitude,
                            latestFilteredPoint.longitude
                        )
                        overlaysHolder.currentLocationMarker.isEnabled = true
                    } else {
                        overlaysHolder.currentLocationMarker.isEnabled = false
                    }

                    if (autoFollow && latestFilteredPoint != null && latestFilteredPoint != lastAnimatedPoint) {
                        val geoTarget = GeoPoint(latestFilteredPoint.latitude, latestFilteredPoint.longitude)
                        if (!hasInitialCentered) {
                            view.controller.setZoom(DEFAULT_MAP_ZOOM)
                            view.controller.setCenter(geoTarget)
                            hasInitialCentered = true
                        } else {
                            view.controller.animateTo(geoTarget)
                        }
                        lastAnimatedPoint = latestFilteredPoint
                    }

                    view.invalidate()
                }
            )

            // Floating Bottom-Right Map Actions (Recenter & Clear Track)
            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(10.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                MapActionChip(
                    icon = Icons.Rounded.MyLocation,
                    label = if (autoFollow) "Following" else "Recenter",
                    accentColor = if (autoFollow) ElectricCyan else TextPrimary,
                    isHighlighted = autoFollow,
                    onClick = {
                        autoFollow = true
                        val target = latestFilteredPoint
                        if (target != null) {
                            if (mapView.zoomLevelDouble < 16.0) {
                                mapView.controller.setZoom(DEFAULT_MAP_ZOOM)
                            }
                            mapView.controller.animateTo(GeoPoint(target.latitude, target.longitude))
                        }
                    }
                )
                MapActionChip(
                    icon = Icons.Rounded.ClearAll,
                    label = "Clear",
                    accentColor = TextSecondary,
                    isHighlighted = false,
                    onClick = onClearTracks
                )
            }
        }

        // Preview-only floating buttons so Compose Preview matches runtime
        if (isInspection) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(10.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                MapActionChip(
                    icon = Icons.Rounded.MyLocation,
                    label = "Following",
                    accentColor = ElectricCyan,
                    isHighlighted = true,
                    onClick = {}
                )
                MapActionChip(
                    icon = Icons.Rounded.ClearAll,
                    label = "Clear",
                    accentColor = TextSecondary,
                    isHighlighted = false,
                    onClick = onClearTracks
                )
            }
        }

        // Top-Left Floating Live Coordinate & Status Overlay
        LiveCoordinateOverlay(
            latestFilteredPoint = latestFilteredPoint,
            isUsingSimulatedLocation = isUsingSimulatedLocation,
            isSosActive = isSosActive,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(10.dp)
        )
    }
}

@Composable
private fun LiveCoordinateOverlay(
    latestFilteredPoint: GpsPoint?,
    isUsingSimulatedLocation: Boolean,
    isSosActive: Boolean,
    modifier: Modifier = Modifier
) {
    val modeLabel = if (isUsingSimulatedLocation) "INDOOR LOCATION" else "LIVE GPS"
    val modeColor = if (isUsingSimulatedLocation) ElectricCyan else NeonGreen

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(11.dp),
        color = ObsidianBg.copy(alpha = 0.88f),
        border = BorderStroke(
            width = 1.dp,
            color = if (isSosActive) CrimsonRed.copy(alpha = 0.7f) else SurfaceCardBorder
        )
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(modeColor.copy(alpha = 0.18f))
                        .border(0.8.dp, modeColor.copy(alpha = 0.55f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 5.dp, vertical = 1.5.dp)
                ) {
                    Text(
                        text = modeLabel,
                        color = modeColor,
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.5.sp
                    )
                }

                if (isSosActive) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(CrimsonRed)
                            .padding(horizontal = 5.dp, vertical = 1.5.dp)
                    ) {
                        Text(
                            text = "SOS ACTIVE",
                            color = Color.White,
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            }

            if (latestFilteredPoint != null) {
                Text(
                    text = String.format(
                        Locale.US,
                        "%.6f, %.6f",
                        latestFilteredPoint.latitude,
                        latestFilteredPoint.longitude
                    ),
                    color = TextPrimary,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                )
            } else {
                Text(
                    text = "Acquiring GPS fix...",
                    color = TextSecondary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun MapActionChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    accentColor: Color,
    isHighlighted: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = ObsidianBg.copy(alpha = 0.88f),
        border = BorderStroke(
            width = 1.dp,
            color = if (isHighlighted) accentColor.copy(alpha = 0.65f) else SurfaceCardBorder
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = accentColor,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = label,
                color = accentColor,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun OsmPreviewCanvas(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.background(Color(0xFF101822))) {
        val gridStep = 28.dp.toPx()
        var x = 0f
        while (x < size.width) {
            drawLine(
                color = SurfaceCardBorder.copy(alpha = 0.25f),
                start = Offset(x, 0f),
                end = Offset(x, size.height),
                strokeWidth = 1f
            )
            x += gridStep
        }
        var y = 0f
        while (y < size.height) {
            drawLine(
                color = SurfaceCardBorder.copy(alpha = 0.25f),
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = 1f
            )
            y += gridStep
        }

        // Single clean location path
        val locationPath = Path().apply {
            moveTo(size.width * 0.16f, size.height * 0.72f)
            cubicTo(
                size.width * 0.35f, size.height * 0.58f,
                size.width * 0.55f, size.height * 0.48f,
                size.width * 0.76f, size.height * 0.36f
            )
        }
        drawPath(
            path = locationPath,
            color = NeonGreen,
            style = Stroke(
                width = 4.dp.toPx(),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )
        )

        // Glowing current location endpoint dot
        val endCenter = Offset(size.width * 0.76f, size.height * 0.36f)
        drawCircle(color = NeonGreen.copy(alpha = 0.28f), radius = 12.dp.toPx(), center = endCenter)
        drawCircle(color = NeonGreen, radius = 6.dp.toPx(), center = endCenter)
    }
}

private fun createCircleDotDrawable(
    context: Context,
    sizeDp: Float,
    fillColor: Int,
    haloColor: Int,
    ringColor: Int
): BitmapDrawable {
    val density = context.resources.displayMetrics.density
    val sizePx = (sizeDp * density).toInt().coerceAtLeast(16)
    val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bitmap)
    val cx = sizePx / 2f
    val cy = sizePx / 2f

    // Outer translucent halo
    val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = haloColor
        style = Paint.Style.FILL
    }
    canvas.drawCircle(cx, cy, sizePx * 0.48f, haloPaint)

    // Core fill circle
    val coreRadius = sizePx * 0.27f
    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = fillColor
        style = Paint.Style.FILL
    }
    canvas.drawCircle(cx, cy, coreRadius, fillPaint)

    // Crisp border ring
    val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ringColor
        style = Paint.Style.STROKE
        strokeWidth = 1.75f * density
    }
    canvas.drawCircle(cx, cy, coreRadius, ringPaint)

    return BitmapDrawable(context.resources, bitmap)
}

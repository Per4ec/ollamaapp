package io.zephyr.local.ui

import io.zephyr.local.ui.components.liquidGlass
import io.zephyr.local.ui.components.appleClickable
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import io.zephyr.local.ui.components.lumenBackground
import io.zephyr.local.ui.theme.Accent
import io.zephyr.local.ui.theme.AccentInk
import io.zephyr.local.ui.theme.Ink
import io.zephyr.local.ui.theme.MoonBlue
import io.zephyr.local.ui.theme.Panel
import io.zephyr.local.ui.theme.PanelHigh
import io.zephyr.local.ui.theme.wash
import io.zephyr.local.ui.theme.TextPrimary
import io.zephyr.local.ui.theme.TextSecondary
import io.zephyr.local.ui.theme.TextTertiary
import java.io.File

/**
 * The one visual identity of Lumen: a single blue crescent moon, exactly the
 * same geometry as the launcher icon. Nothing behind it — no disc, no ring and
 * no dot.
 *
 * Other seeds are calm monochrome moon phases for the picker. Seed 0 is the
 * default and therefore identical to the app icon.
 */
@Composable
fun UserAvatar(
    seed: Int,
    name: String,
    size: Dp = 40.dp,
    modifier: Modifier = Modifier,
    imagePath: String? = null
) {
    if (!imagePath.isNullOrBlank()) {
        val file = File(imagePath)
        if (file.exists()) {
            AsyncImage(
                model = file,
                contentDescription = "Аватар $name",
                contentScale = ContentScale.Crop,
                modifier = modifier
                    .size(size)
                    .clip(CircleShape)
            )
            return
        }
    }
    Canvas(modifier.size(size)) {
        val s = this.size.minDimension
        val c = Offset(s / 2f, s / 2f)
        val variant = seed.coerceIn(0, 5)
        val color = when (variant) {
            0 -> MoonBlue
            1 -> Color(0xFFE6E6E6)
            2 -> Color(0xFFD6D6D6)
            3 -> Color(0xFFCFCFCF)
            4 -> Color(0xFFDEDEDE)
            else -> Color(0xFFC4C4C4)
        }
        val cutX = when (variant) {
            2 -> 0.705f
            3 -> 0.575f
            4 -> 0.660f
            5 -> 0.620f
            else -> 0.625f
        }
        val cutY = when (variant) {
            1 -> 0.355f
            2 -> 0.400f
            3 -> 0.455f
            4 -> 0.335f
            5 -> 0.420f
            else -> 0.395f
        }
        val cutR = when (variant) {
            2 -> 0.275f
            3 -> 0.315f
            4 -> 0.290f
            5 -> 0.305f
            else -> 0.30f
        }
        rotate((variant - 1).coerceAtLeast(0) * 18f, pivot = c) {
            val outer = Path().apply { addOval(Rect(center = c, radius = s * 0.34f)) }
            val cut = Path().apply {
                addOval(Rect(center = Offset(s * cutX, s * cutY), radius = s * cutR))
            }
            val crescent = Path().apply { op(outer, cut, PathOperation.Difference) }
            drawPath(crescent, color)
        }
    }
}

@Composable
fun RegistrationScreen(
    onDone: (String, String, Int, String?) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var step by rememberSaveable { mutableIntStateOf(1) }
    var nick by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var seed by rememberSaveable { mutableIntStateOf(0) }
    var customAvatar by rememberSaveable { mutableStateOf<String?>(null) }

    // System Photo Picker (or its backport): no storage permission is required.
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val target = File(context.filesDir, "avatar_custom.img")
                val temp = File(context.filesDir, "avatar_custom.tmp")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    temp.outputStream().use { output -> input.copyTo(output) }
                } ?: error("Нет доступа к выбранному изображению")
                if (target.exists()) target.delete()
                if (!temp.renameTo(target)) {
                    temp.copyTo(target, overwrite = true)
                    temp.delete()
                }
                target.absolutePath
            }.onSuccess { path ->
                customAvatar = path
                seed = 0
            }
        }
    }

    BackHandler(enabled = step == 2) { step = 1 }

    AnimatedContent(
        targetState = step,
        transitionSpec = {
            if (targetState > initialState) {
                (fadeIn(tween(260)) + slideInHorizontally(tween(300)) { it / 8 })
                    .togetherWith(fadeOut(tween(150)) + slideOutHorizontally(tween(180)) { -it / 10 })
            } else {
                (fadeIn(tween(260)) + slideInHorizontally(tween(300)) { -it / 8 })
                    .togetherWith(fadeOut(tween(150)) + slideOutHorizontally(tween(180)) { it / 10 })
            }
        },
        label = "registrationSteps",
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
    ) { current ->
        when (current) {
            1 -> StepOne(
                nick = nick,
                password = password,
                onNick = { nick = it.take(24) },
                onPassword = { password = it.take(64) },
                onNext = { step = 2 }
            )

            else -> StepTwo(
                nick = nick,
                seed = seed,
                customAvatar = customAvatar,
                onSeed = {
                    seed = it
                    customAvatar = null
                },
                onPickImage = {
                    gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                onNext = {
                    if (nick.isNotBlank() && password.isNotBlank()) {
                        onDone(nick.trim(), password, seed, customAvatar)
                    }
                }
            )
        }
    }
}

@Composable
private fun StepOne(
    nick: String,
    password: String,
    onNick: (String) -> Unit,
    onPassword: (String) -> Unit,
    onNext: () -> Unit
) {
    val ready = nick.isNotBlank() && password.isNotBlank()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 26.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            "Зарегистрируйтесь в Lumen",
            style = MaterialTheme.typography.headlineMedium,
            color = TextPrimary,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 26.dp)
        )
        OutlinedTextField(
            value = nick,
            onValueChange = onNick,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge,
            label = { Text("Ник", color = TextTertiary) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            colors = registrationFieldColors(),
            shape = RoundedCornerShape(16.dp)
        )
        Spacer(Modifier.height(14.dp))
        OutlinedTextField(
            value = password,
            onValueChange = onPassword,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge,
            label = { Text("Пароль", color = TextTertiary) },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Done
            ),
            colors = registrationFieldColors(),
            shape = RoundedCornerShape(16.dp)
        )
        Spacer(Modifier.height(26.dp))
        RegistrationButton(text = "Далее", enabled = ready, onClick = onNext)
    }
}

@Composable
private fun StepTwo(
    nick: String,
    seed: Int,
    customAvatar: String?,
    onSeed: (Int) -> Unit,
    onPickImage: () -> Unit,
    onNext: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.weight(0.55f))
        Text(
            "Выберите аватарку",
            style = MaterialTheme.typography.headlineMedium,
            color = TextPrimary,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "Можно загрузить своё фото или оставить луну Lumen",
            style = MaterialTheme.typography.bodySmall,
            color = TextTertiary,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(22.dp))

        Box(
            modifier = Modifier
                .size(112.dp)
                .clip(CircleShape)
                .background(PanelHigh)
                .border(1.5.dp, Accent, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            UserAvatar(seed = seed, name = nick, size = 112.dp, imagePath = customAvatar)
        }
        Spacer(Modifier.height(16.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(if (customAvatar != null) Accent else Panel)
                .appleClickable(glowColor = Accent, onClick = onPickImage)
                .padding(vertical = 13.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                if (customAvatar != null) "Загрузить другое фото" else "Загрузить из галереи",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = if (customAvatar != null) AccentInk else TextPrimary
            )
        }
        Spacer(Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            repeat(2) { index ->
                AvatarChoice(
                    seed = index,
                    selected = customAvatar == null && seed == index,
                    onClick = { onSeed(index) },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Spacer(Modifier.weight(1f))
        RegistrationButton(
            text = "Далее",
            enabled = nick.isNotBlank(),
            onClick = onNext
        )
        Spacer(Modifier.height(26.dp))
    }
}

@Composable
private fun AvatarChoice(
    seed: Int,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(22.dp)
    Box(
        modifier = modifier
            .height(78.dp)
            .clip(shape)
            .background(PanelHigh)
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) Accent else wash(0.07f),
                shape = shape
            )
            .appleClickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        UserAvatar(seed = seed, name = "", size = 52.dp)
    }
}

@Composable
private fun RegistrationButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(if (enabled) Accent else Panel)
            .appleClickable(enabled = enabled, glowColor = AccentInk, onClick = onClick)
            .padding(vertical = 15.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = if (enabled) AccentInk else TextTertiary
        )
    }
}

@Composable
private fun registrationFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = TextPrimary,
    unfocusedTextColor = TextPrimary,
    cursorColor = Accent,
    focusedBorderColor = Accent.copy(alpha = 0.55f),
    unfocusedBorderColor = wash(0.10f),
    focusedContainerColor = Color.Transparent,
    unfocusedContainerColor = Color.Transparent
)


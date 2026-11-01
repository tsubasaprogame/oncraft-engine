package org.oncraft.ui.desktop.activity

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jetbrains.skia.Image
import org.oncraft.activity.model.ImageManifest
import java.io.File

/**
 * Панель изображения сцены квеста (ACTIVITY Фаза 4a, пункт 7).
 *
 * ## Почему здесь свой загрузчик, а не AssetLoader
 *
 * `render/AssetLoader` прибит к `content/assets` — это спрайты кораблей и
 * планет. Картинки квестов живут в `content/images` и адресуются через
 * [ImageManifest]. Разные корни, разные жизненные циклы: ассеты — часть
 * движка, картинки — часть контента (и в будущем приедут из UGC-паков).
 *
 * ## Почему `imageId`, а не путь
 *
 * Если бы панель хранила путь, переименование файла ломало бы контент молча.
 * `imageId` резолвится через манифест, а манифест проверяется валидатором
 * при сборке контента: отсутствующий файл виден заранее, а не на экране
 * игрока.
 *
 * ## Три состояния, ни одно не падает
 *
 * | Состояние | Что видит игрок |
 * |---|---|
 * | `imageId == null` | «Нет изображения» — у шага просто нет картинки |
 * | `imageId` есть, в манифесте нет | «Нет в каталоге: <id>» — рассинхрон контента |
 * | файл не читается | «Не загружено: <id>» — файл битый или удалён |
 *
 * Падать в UI нельзя: сломанная картинка не должна убивать квест.
 */
@Composable
fun ImageView(
    imageId: String?,
    manifest: ImageManifest,
    imagesBaseDir: File,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0D111A), RoundedCornerShape(8.dp))
            .border(1.dp, Color(0xFF3E5063), RoundedCornerShape(8.dp))
            .padding(8.dp),
        contentAlignment = Alignment.Center,
    ) {
        when {
            imageId.isNullOrBlank() -> PlaceholderText("Нет изображения")

            else -> {
                // Кэш по (id, корень): пересборка композиции не должна читать
                // диск заново. Ключ включает корень, чтобы тесты с временным
                // каталогом не получали картинку из настоящего content/images.
                val bitmap: ImageBitmap? = remember(imageId, imagesBaseDir) {
                    loadImage(manifest, imageId, imagesBaseDir)
                }
                val entry = manifest.find(imageId)
                if (entry == null) {
                    PlaceholderText("Нет в каталоге: $imageId")
                } else if (bitmap == null) {
                    PlaceholderText("Не загружено: $imageId")
                } else {
                    Image(
                        bitmap = bitmap,
                        contentDescription = imageId,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

@Composable
private fun PlaceholderText(text: String) {
    Text(
        text = text,
        color = Color(0xFF5C7C9E),
        fontSize = 13.sp,
        fontFamily = FontFamily.Monospace,
        textAlign = TextAlign.Center,
    )
}

/**
 * Прочитать файл по записи манифеста.
 *
 * Возвращает `null` на любую проблему — вызывающий покажет заглушку.
 * Исключения наружу не идут: битый PNG не должен ронять экран квеста.
 */
private fun loadImage(
    manifest: ImageManifest,
    imageId: String,
    imagesBaseDir: File,
): ImageBitmap? {
    val entry = manifest.find(imageId) ?: return null
    return try {
        val file = File(imagesBaseDir, entry.path)
        if (!file.isFile) return null
        Image.makeFromEncoded(file.readBytes()).toComposeImageBitmap()
    } catch (e: Exception) {
        System.err.println("[ImageView] failed to load '$imageId': ${e.message}")
        null
    }
}

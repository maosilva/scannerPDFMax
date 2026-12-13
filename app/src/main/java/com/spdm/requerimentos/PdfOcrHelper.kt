package com.spdm.requerimentos

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume

object PdfOcrHelper {

    suspend fun extrairTextoCamada(context: Context, pdfFile: File): String = withContext(Dispatchers.IO) {
        try {
            PDFBoxResourceLoader.init(context.applicationContext)
            PDDocument.load(pdfFile).use { doc ->
                val stripper = PDFTextStripper().apply {
                    startPage = 1
                    endPage = 1
                }
                return@withContext stripper.getText(doc) ?: ""
            }
        } catch (_: Exception) { }
        ""
    }

    suspend fun extrairTextoOcrTopo(pdfFile: File): String = withContext(Dispatchers.IO) {
        try {
            ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                PdfRenderer(descriptor).use { renderer ->
                    if (renderer.pageCount == 0) return@withContext ""
                    renderer.openPage(0).use { page ->
                        val targetWidth = 2480
                        val scale = targetWidth.toFloat() / page.width
                        val cropHeight = (page.height * scale * 0.45f).toInt().coerceAtLeast(1)

                        val bitmap = Bitmap.createBitmap(targetWidth, cropHeight, Bitmap.Config.ARGB_8888)
                        Canvas(bitmap).drawColor(Color.WHITE)
                        val matrix = Matrix().apply { setScale(scale, scale) }
                        page.render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                        return@withContext reconhecerTexto(bitmap)
                    }
                }
            }
        } catch (_: Exception) { }
        ""
    }

    suspend fun renderizarPreviewPagina1(pdfFile: File): Bitmap? = withContext(Dispatchers.IO) {
        try {
            ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                PdfRenderer(descriptor).use { renderer ->
                    if (renderer.pageCount == 0) return@withContext null
                    renderer.openPage(0).use { page ->
                        val targetWidth = 1200
                        val scale = targetWidth.toFloat() / page.width
                        val targetHeight = (page.height * scale).toInt().coerceAtLeast(1)

                        val bitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                        Canvas(bitmap).drawColor(Color.WHITE)
                        val matrix = Matrix().apply { setScale(scale, scale) }
                        page.render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        return@withContext bitmap
                    }
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun reconhecerTexto(bitmap: Bitmap): String = suspendCancellableCoroutine { cont ->
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val image = InputImage.fromBitmap(bitmap, 0)
        recognizer.process(image)
            .addOnSuccessListener { result ->
                bitmap.recycle()
                cont.resume(result.text ?: "")
            }
            .addOnFailureListener {
                bitmap.recycle()
                cont.resume("")
            }
    }
}
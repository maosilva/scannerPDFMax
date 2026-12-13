package com.spdm.requerimentos

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream

data class ResultadoSalvamento(
    val uri: Uri,
    val nomeArquivo: String,
    val pastaDescricao: String
)

object ArquivoHelper {

    private const val SUBPASTA_PADRAO = "Requerimentos Processados"

    suspend fun copiarParaCache(context: Context, origemUri: Uri): File = withContext(Dispatchers.IO) {
        val destino = File(context.cacheDir, "requerimento_atual.pdf")
        context.contentResolver.openInputStream(origemUri)?.use { input ->
            destino.outputStream().use { output ->
                input.copyTo(output)
            }
        } ?: throw IllegalStateException("Não foi possível ler o PDF selecionado.")
        destino
    }

    suspend fun salvarPdf(
        context: Context,
        arquivoOrigem: File,
        nomeBase: String,
        pastaSafUri: Uri?
    ): ResultadoSalvamento = withContext(Dispatchers.IO) {
        if (pastaSafUri != null) {
            return@withContext salvarEmPastaSaf(context, arquivoOrigem, nomeBase, pastaSafUri)
        }
        return@withContext salvarEmDownloads(context, arquivoOrigem, nomeBase)
    }

    private fun salvarEmPastaSaf(
        context: Context,
        arquivoOrigem: File,
        nomeBase: String,
        pastaSafUri: Uri
    ): ResultadoSalvamento {
        val pasta = DocumentFile.fromTreeUri(context, pastaSafUri)
            ?: throw IllegalStateException("Pasta de destino inacessível.")

        var nomeFinal = "$nomeBase.pdf"
        var n = 2
        while (pasta.findFile(nomeFinal) != null) {
            nomeFinal = "$nomeBase ($n).pdf"
            n++
        }

        val novoArquivo = pasta.createFile("application/pdf", nomeFinal)
            ?: throw IllegalStateException("Não foi possível criar o arquivo na pasta escolhida.")

        context.contentResolver.openOutputStream(novoArquivo.uri)?.use { out ->
            FileInputStream(arquivoOrigem).use { input -> input.copyTo(out) }
        } ?: throw IllegalStateException("Erro ao gravar PDF.")

        return ResultadoSalvamento(
            uri = novoArquivo.uri,
            nomeArquivo = nomeFinal,
            pastaDescricao = pasta.name ?: "Pasta selecionada"
        )
    }

    private fun salvarEmDownloads(
        context: Context,
        arquivoOrigem: File,
        nomeBase: String
    ): ResultadoSalvamento {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val pastaRelativa = "${Environment.DIRECTORY_DOWNLOADS}/$SUBPASTA_PADRAO"
            var nomeFinal = "$nomeBase.pdf"
            var n = 2
            while (existeNoMediaStore(context, pastaRelativa, nomeFinal)) {
                nomeFinal = "$nomeBase ($n).pdf"
                n++
            }

            val valores = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, nomeFinal)
                put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
                put(MediaStore.Downloads.RELATIVE_PATH, pastaRelativa)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }

            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, valores)
                ?: throw IllegalStateException("Não foi possível criar arquivo em Downloads.")

            try {
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(arquivoOrigem).use { input -> input.copyTo(out) }
                } ?: throw IllegalStateException("Erro ao gravar arquivo em Downloads.")

                valores.clear()
                valores.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, valores, null, null)
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }

            return ResultadoSalvamento(
                uri = uri,
                nomeArquivo = nomeFinal,
                pastaDescricao = "Downloads/$SUBPASTA_PADRAO"
            )
        } else {
            @Suppress("DEPRECATION")
            val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val pasta = File(downloadsDir, SUBPASTA_PADRAO)
            if (!pasta.exists()) pasta.mkdirs()

            var nomeFinal = "$nomeBase.pdf"
            var n = 2
            while (File(pasta, nomeFinal).exists()) {
                nomeFinal = "$nomeBase ($n).pdf"
                n++
            }
            val destino = File(pasta, nomeFinal)
            arquivoOrigem.copyTo(destino, overwrite = false)
            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                destino
            )

            return ResultadoSalvamento(
                uri = contentUri,
                nomeArquivo = nomeFinal,
                pastaDescricao = "Downloads/$SUBPASTA_PADRAO"
            )
        }
    }

    private fun existeNoMediaStore(
        context: Context,
        pastaRelativa: String,
        nomeArquivo: String
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val projection = arrayOf(MediaStore.Downloads._ID)
        val selection = "${MediaStore.Downloads.DISPLAY_NAME} = ? AND ${MediaStore.Downloads.RELATIVE_PATH} LIKE ?"
        val args = arrayOf(nomeArquivo, "$pastaRelativa%")
        context.contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            projection, selection, args, null
        )?.use { cursor ->
            return cursor.count > 0
        }
        return false
    }

    fun compartilharPdf(context: Context, uri: Uri, titulo: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Enviar $titulo"))
    }
}
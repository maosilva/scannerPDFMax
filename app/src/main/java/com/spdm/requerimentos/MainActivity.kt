package com.spdm.requerimentos

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Today
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.documentfile.provider.DocumentFile
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter

sealed class EstadoTela {
    data object Inicio : EstadoTela()
    data class Processando(val mensagem: String) : EstadoTela()
    data class Revisao(
        val arquivoPdf: File,
        val preview: Bitmap?,
        val camposIniciais: CamposExtraidos
    ) : EstadoTela()
    data class Sucesso(val resultado: ResultadoSalvamento) : EstadoTela()
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                AppRequerimentos(activity = this)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppRequerimentos(activity: Activity) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("config_req", Context.MODE_PRIVATE) }

    var pastaDestinoUri by remember {
        mutableStateOf(prefs.getString("pasta_destino_uri", null)?.let { Uri.parse(it) })
    }
    var estado by remember { mutableStateOf<EstadoTela>(EstadoTela.Inicio) }
    var erroMensagem by remember { mutableStateOf<String?>(null) }

    fun processarUri(uri: Uri) {
        erroMensagem = null
        estado = EstadoTela.Processando("Lendo PDF e executando OCR...")
        scope.launch {
            try {
                val arquivo = ArquivoHelper.copiarParaCache(context, uri)
                val preview = PdfOcrHelper.renderizarPreviewPagina1(arquivo)
                val textoCamada = PdfOcrHelper.extrairTextoCamada(context, arquivo)
                var campos = RequerimentoParser.extrairCampos(textoCamada)

                if (campos.tipo != TipoRequerimento.MANUAL &&
                    (campos.numero == null || campos.setor == null || campos.data == null)
                ) {
                    val textoOcr = PdfOcrHelper.extrairTextoOcrTopo(arquivo)
                    val camposOcr = RequerimentoParser.extrairCampos(textoOcr)
                    campos = if (camposOcr.tipo == TipoRequerimento.MANUAL) {
                        CamposExtraidos(
                            numero = null,
                            setor = campos.setor ?: camposOcr.setor,
                            data = campos.data ?: camposOcr.data,
                            tipo = TipoRequerimento.MANUAL
                        )
                    } else {
                        CamposExtraidos(
                            numero = campos.numero ?: camposOcr.numero,
                            setor = campos.setor ?: camposOcr.setor,
                            data = campos.data ?: camposOcr.data,
                            tipo = campos.tipo
                        )
                    }
                }
                estado = EstadoTela.Revisao(arquivo, preview, campos)
            } catch (e: Exception) {
                erroMensagem = "Falha ao processar PDF: ${e.localizedMessage ?: "erro desconhecido"}"
                estado = EstadoTela.Inicio
            }
        }
    }

    val scannerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val scanResult = GmsDocumentScanningResult.fromActivityResultIntent(result.data)
            val pdfUri = scanResult?.pdf?.uri
            if (pdfUri != null) {
                processarUri(pdfUri)
            } else {
                erroMensagem = "O scanner não retornou um PDF."
            }
        }
    }

    val abrirPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            processarUri(uri)
        }
    }

    val escolherPastaLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            try {
                context.contentResolver.takePersistableUriPermission(uri, flags)
            } catch (_: Exception) { }
            pastaDestinoUri = uri
            prefs.edit().putString("pasta_destino_uri", uri.toString()).apply()
        }
    }

    fun iniciarScanner() {
        erroMensagem = null
        val options = GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(10)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_PDF)
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build()

        GmsDocumentScanning.getClient(options)
            .getStartScanIntent(activity)
            .addOnSuccessListener { intentSender ->
                scannerLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
            }
            .addOnFailureListener { e ->
                erroMensagem = "Erro ao abrir scanner: ${e.localizedMessage ?: "verifique Google Play Services"}"
            }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Requerimentos SPDM") },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer
                )
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when (val tela = estado) {
                is EstadoTela.Inicio -> {
                    TelaInicio(
                        pastaDestinoDescricao = pastaDestinoUri?.let {
                            DocumentFile.fromTreeUri(context, it)?.name ?: "Pasta escolhida"
                        } ?: "Downloads/Requerimentos Processados",
                        temPastaPersonalizada = pastaDestinoUri != null,
                        erroMensagem = erroMensagem,
                        onEscanear = { iniciarScanner() },
                        onAbrirPdf = { abrirPdfLauncher.launch(arrayOf("application/pdf")) },
                        onEscolherPasta = { escolherPastaLauncher.launch(null) },
                        onResetarPasta = {
                            pastaDestinoUri = null
                            prefs.edit().remove("pasta_destino_uri").apply()
                        }
                    )
                }

                is EstadoTela.Processando -> {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(16.dp))
                        Text(tela.mensagem, style = MaterialTheme.typography.bodyLarge)
                    }
                }

                is EstadoTela.Revisao -> {
                    TelaRevisao(
                        arquivoPdf = tela.arquivoPdf,
                        preview = tela.preview,
                        camposIniciais = tela.camposIniciais,
                        pastaDestinoDescricao = pastaDestinoUri?.let {
                            DocumentFile.fromTreeUri(context, it)?.name ?: "Pasta escolhida"
                        } ?: "Downloads/Requerimentos Processados",
                        onCancelar = { estado = EstadoTela.Inicio },
                        onSalvar = { nomeBase ->
                            estado = EstadoTela.Processando("Salvando PDF...")
                            scope.launch {
                                try {
                                    val res = ArquivoHelper.salvarPdf(
                                        context = context,
                                        arquivoOrigem = tela.arquivoPdf,
                                        nomeBase = nomeBase,
                                        pastaSafUri = pastaDestinoUri
                                    )
                                    estado = EstadoTela.Sucesso(res)
                                } catch (e: Exception) {
                                    erroMensagem = "Erro ao salvar: ${e.localizedMessage}"
                                    estado = tela
                                }
                            }
                        }
                    )
                }

                is EstadoTela.Sucesso -> {
                    TelaSucesso(
                        resultado = tela.resultado,
                        onCompartilhar = {
                            ArquivoHelper.compartilharPdf(
                                context,
                                tela.resultado.uri,
                                tela.resultado.nomeArquivo
                            )
                        },
                        onEscanearProximo = { iniciarScanner() },
                        onVoltarInicio = { estado = EstadoTela.Inicio }
                    )
                }
            }
        }
    }
}

@Composable
fun TelaInicio(
    pastaDestinoDescricao: String,
    temPastaPersonalizada: Boolean,
    erroMensagem: String?,
    onEscanear: () -> Unit,
    onAbrirPdf: () -> Unit,
    onEscolherPasta: () -> Unit,
    onResetarPasta: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "Digitalizar e Renomear Requisições",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Escaneie o requerimento pela câmera ou abra um PDF. O app lê número, setor e data automaticamente e salva no padrão certo.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (erroMensagem != null) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
            ) {
                Text(
                    text = erroMensagem,
                    modifier = Modifier.padding(12.dp),
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            }
        }

        Button(
            onClick = onEscanear,
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
        ) {
            Icon(Icons.Default.CameraAlt, contentDescription = null)
            Spacer(Modifier.width(12.dp))
            Text("Escanear com a Câmera", style = MaterialTheme.typography.titleMedium)
        }

        OutlinedButton(
            onClick = onAbrirPdf,
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
        ) {
            Icon(Icons.Default.FolderOpen, contentDescription = null)
            Spacer(Modifier.width(12.dp))
            Text("Abrir PDF existente")
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Pasta de destino", style = MaterialTheme.typography.labelLarge)
                Text(pastaDestinoDescricao, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = onEscolherPasta) {
                        Text("Alterar pasta")
                    }
                    if (temPastaPersonalizada) {
                        TextButton(onClick = onResetarPasta) {
                            Text("Usar Downloads")
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun TelaRevisao(
    arquivoPdf: File,
    preview: Bitmap?,
    camposIniciais: CamposExtraidos,
    pastaDestinoDescricao: String,
    onCancelar: () -> Unit,
    onSalvar: (String) -> Unit
) {
    var tipo by remember(arquivoPdf) { mutableStateOf(camposIniciais.tipo) }
    var numero by remember(arquivoPdf) { mutableStateOf(camposIniciais.numero ?: "") }
    var setor by remember(arquivoPdf) { mutableStateOf(camposIniciais.setor ?: "") }
    var data by remember(arquivoPdf) { mutableStateOf(camposIniciais.data ?: "") }
    var erroValidacao by remember { mutableStateOf<String?>(null) }
    var mostrarZoom by remember { mutableStateOf(false) }

    val numeroFmt = if (tipo == TipoRequerimento.SISTEMA) {
        RequerimentoParser.formatarNumeroDigitado(numero)
    } else null
    val dataFmt = RequerimentoParser.normalizarDataDigitada(data)
    val setorFmt = RequerimentoParser.formatarSetor(setor)

    val previaNome = buildString {
        if (tipo == TipoRequerimento.SISTEMA) {
            append(numeroFmt ?: (numero.ifBlank { "<numero>" }))
            append(" ")
        }
        append(setorFmt?.ifBlank { null } ?: "<setor>")
        append(" ")
        append(dataFmt ?: (data.ifBlank { "<dd-mm-aaaa>" }))
        append(".pdf")
    }

    if (mostrarZoom && preview != null) {
        Dialog(
            onDismissRequest = { mostrarZoom = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .clickable { mostrarZoom = false }
            ) {
                Image(
                    bitmap = preview.asImageBitmap(),
                    contentDescription = "Visualização ampliada",
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(8.dp),
                    contentScale = ContentScale.Fit
                )
                IconButton(
                    onClick = { mostrarZoom = false },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(16.dp)
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Fechar", tint = Color.White)
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (preview != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFFEEEEEE))
                    .clickable { mostrarZoom = true }
            ) {
                Image(
                    bitmap = preview.asImageBitmap(),
                    contentDescription = "Prévia do PDF",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit
                )
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp),
                    shape = RoundedCornerShape(8.dp),
                    color = Color.Black.copy(alpha = 0.65f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.ZoomIn,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Toque para ampliar", color = Color.White, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = tipo == TipoRequerimento.SISTEMA,
                onClick = { tipo = TipoRequerimento.SISTEMA },
                label = { Text("Sistema (com nº)") }
            )
            FilterChip(
                selected = tipo == TipoRequerimento.MANUAL,
                onClick = { tipo = TipoRequerimento.MANUAL },
                label = { Text("Manual (sem nº)") }
            )
        }

        if (tipo == TipoRequerimento.SISTEMA) {
            OutlinedTextField(
                value = numero,
                onValueChange = { numero = it; erroValidacao = null },
                label = { Text("Número da requisição") },
                placeholder = { Text("Ex.: 33.219.532 ou 33219532") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth()
            )
        }

        Text("Setor rápido:", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            RequerimentoParser.SETORES_RAPIDOS.take(3).forEach { item ->
                FilterChip(
                    selected = RequerimentoParser.formatarSetor(setor) == item.sigla,
                    onClick = { setor = item.nomeCompleto; erroValidacao = null },
                    label = { Text(item.sigla) }
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            RequerimentoParser.SETORES_RAPIDOS.drop(3).forEach { item ->
                FilterChip(
                    selected = RequerimentoParser.formatarSetor(setor) == item.sigla,
                    onClick = { setor = item.nomeCompleto; erroValidacao = null },
                    label = { Text(item.sigla) }
                )
            }
        }

        OutlinedTextField(
            value = setor,
            onValueChange = { setor = it; erroValidacao = null },
            label = {
                Text(if (tipo == TipoRequerimento.MANUAL) "Setor requisitante" else "Setor de atendimento")
            },
            placeholder = { Text("Ex.: Farmácia UTI ou outro setor") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = data,
                onValueChange = { data = it; erroValidacao = null },
                label = {
                    Text(if (tipo == TipoRequerimento.MANUAL) "Data" else "Data da baixa")
                },
                placeholder = { Text("dd/mm/aaaa") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f)
            )
            OutlinedButton(
                onClick = {
                    data = LocalDate.now().format(DateTimeFormatter.ofPattern("dd-MM-yyyy"))
                    erroValidacao = null
                },
                modifier = Modifier.padding(top = 6.dp)
            ) {
                Icon(Icons.Default.Today, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Hoje")
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text("Nome final do arquivo:", style = MaterialTheme.typography.labelMedium)
                Text(previaNome, fontWeight = FontWeight.Bold)
                Text(
                    "Destino: $pastaDestinoDescricao",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
        }

        if (erroValidacao != null) {
            Text(
                text = erroValidacao!!,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedButton(
                onClick = onCancelar,
                modifier = Modifier.weight(1f)
            ) {
                Text("Pular / Voltar")
            }
            Button(
                onClick = {
                    val numOk = if (tipo == TipoRequerimento.SISTEMA) {
                        RequerimentoParser.formatarNumeroDigitado(numero)
                    } else null

                    val dataOk = RequerimentoParser.normalizarDataDigitada(data)
                    val setorOk = RequerimentoParser.formatarSetor(setor)

                    when {
                        tipo == TipoRequerimento.SISTEMA && numOk == null ->
                            erroValidacao = "Informe um número válido (8 dígitos, ex.: 33219532)."
                        setorOk.isNullOrBlank() ->
                            erroValidacao = "Informe o setor."
                        dataOk == null ->
                            erroValidacao = "Informe uma data válida (ex.: 21/11/2026)."
                        else -> {
                            val nomeBase = RequerimentoParser.montarNomeBase(numOk, setorOk, dataOk)
                            onSalvar(nomeBase)
                        }
                    }
                },
                modifier = Modifier.weight(1.4f)
            ) {
                Icon(Icons.Default.Save, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Salvar PDF")
            }
        }
    }
}

@Composable
fun TelaSucesso(
    resultado: ResultadoSalvamento,
    onCompartilhar: () -> Unit,
    onEscanearProximo: () -> Unit,
    onVoltarInicio: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = Icons.Default.CheckCircle,
            contentDescription = null,
            tint = Color(0xFF2E7D32),
            modifier = Modifier.size(72.dp)
        )
        Spacer(Modifier.height(16.dp))
        Text("PDF salvo com sucesso!", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(resultado.nomeArquivo, fontWeight = FontWeight.SemiBold)
        Text(
            "Pasta: ${resultado.pastaDescricao}",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(28.dp))

        Button(
            onClick = onEscanearProximo,
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
        ) {
            Icon(Icons.Default.CameraAlt, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Escanear Próximo")
        }
        Spacer(Modifier.height(12.dp))
        FilledTonalButton(
            onClick = onCompartilhar,
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
        ) {
            Icon(Icons.Default.Share, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Compartilhar PDF")
        }
        Spacer(Modifier.height(12.dp))
        TextButton(onClick = onVoltarInicio) {
            Text("Voltar ao início")
        }
    }
}
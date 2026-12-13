package com.spdm.requerimentos

import java.text.Normalizer
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

enum class TipoRequerimento { SISTEMA, MANUAL }

data class CamposExtraidos(
    val numero: String? = null,
    val setor: String? = null,
    val data: String? = null,
    val tipo: TipoRequerimento = TipoRequerimento.SISTEMA
)

data class SetorRapido(val sigla: String, val nomeCompleto: String)

object RequerimentoParser {

    val SETORES_RAPIDOS = listOf(
        SetorRapido("FC", "Farmácia Central"),
        SetorRapido("FUTI", "Farmácia UTI"),
        SetorRapido("HSC", "Farmácia Hospital Santa Catarina"),
        SetorRapido("CME", "CME"),
        SetorRapido("Banho", "Satélite")
    )

    fun removerAcentos(texto: String?): String {
        if (texto.isNullOrBlank()) return ""
        val norm = Normalizer.normalize(texto, Normalizer.Form.NFD)
        return norm.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
    }

    fun formatarSetor(setor: String?): String? {
        if (setor.isNullOrBlank()) return null
        val limpo = setor.replace(Regex("\\s*-\\s*HMM\\w+\\s*$"), "").trim()
        val chave = removerAcentos(limpo).lowercase()

        return when {
            chave == "fc" -> "FC"
            chave == "hsc" -> "HSC"
            chave == "futi" -> "FUTI"
            chave == "cme" -> "CME"
            chave == "banho" -> "Banho"
            chave.contains(Regex("farmacia\\s+centro\\s+cirurgico")) -> "FC"
            chave.contains(Regex("farmacia\\s+central")) -> "FC"
            chave.contains(Regex("farmacia\\s+hospital\\s+santa\\s+catarina")) -> "HSC"
            chave.contains(Regex("farmacia\\s+uti")) -> "FUTI"
            chave.contains(Regex("^cme\\b")) -> "CME"
            chave.contains(Regex("satelite")) -> "Banho"
            else -> limpo.replace(Regex("[\\\\/:*?\"<>|]"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
        }
    }

    fun formatarNumeroDigitado(entrada: String): String? {
        val trim = entrada.trim()
        val digitos = trim.filter { it.isDigit() }
        if (digitos.length == 8) {
            return "${digitos.substring(0, 2)}.${digitos.substring(2, 5)}.${digitos.substring(5, 8)}"
        }
        if (Regex("^\\d{1,3}(\\.\\d{3}){2}$").matches(trim)) {
            return trim
        }
        return null
    }

    fun normalizarDataDigitada(entrada: String): String? {
        val trim = entrada.trim()
        val digitos = trim.filter { it.isDigit() }
        val candidato = if (digitos.length == 8 && !trim.contains("/") && !trim.contains("-")) {
            "${digitos.substring(0, 2)}/${digitos.substring(2, 4)}/${digitos.substring(4, 8)}"
        } else {
            trim
        }
        val formatos = listOf(
            "dd/MM/yyyy", "dd-MM-yyyy", "d/M/yyyy",
            "dd/MM/yy", "dd-MM-yy", "d/M/yy"
        )
        for (fmt in formatos) {
            try {
                val dt = LocalDate.parse(candidato, DateTimeFormatter.ofPattern(fmt))
                return dt.format(DateTimeFormatter.ofPattern("dd-MM-yyyy"))
            } catch (_: DateTimeParseException) { }
        }
        return null
    }

    fun extrairCampos(texto: String?): CamposExtraidos {
        if (texto.isNullOrBlank()) return CamposExtraidos()

        val semAcentoLower = removerAcentos(texto).lowercase()
        val tipo = if (
            semAcentoLower.contains(Regex("setor\\s+requisitante")) ||
            semAcentoLower.contains(Regex("requisicao\\s+de\\s+medicamento"))
        ) {
            TipoRequerimento.MANUAL
        } else {
            TipoRequerimento.SISTEMA
        }

        var numero: String? =
            Regex("(?i)requisi\\w*\\s*:?\\s*(\\d{1,3}(?:\\.\\d{3}){2})\\b")
                .find(texto)?.groupValues?.get(1)
                ?: Regex("\\b(\\d{1,3}(?:\\.\\d{3}){2})\\b")
                    .find(texto)?.groupValues?.get(1)
                ?: Regex("(?i)requisi\\w*\\s*:?\\s*(\\d{1,3})[.,\\s](\\d{3})[.,\\s](\\d{3})\\b")
                    .find(texto)?.let { m ->
                        "${m.groupValues[1]}.${m.groupValues[2]}.${m.groupValues[3]}"
                    }

        if (numero == null) {
            val barras = Regex("\\b(\\d{8})\\b")
                .findAll(texto)
                .map { it.groupValues[1] }
                .distinct()
                .toList()
            if (barras.size == 1) {
                val d = barras[0]
                numero = "${d.substring(0, 2)}.${d.substring(2, 5)}.${d.substring(5, 8)}"
            }
        }

        var setor: String? =
            Regex("(?im)setor\\s+(?:de\\s+)?atendimento\\s*:?\\s+(.+?)(?:\\s{2,}|$)")
                .find(texto)?.groupValues?.get(1)?.trim()
                ?: Regex("(?im)local\\s+(?:de\\s+)?destino\\s*:?\\s+(.+?)(?:\\s{2,}|$)")
                    .find(texto)?.groupValues?.get(1)?.trim()

        if (setor == null) {
            val conhecidos = listOf(
                Regex("farmacia\\s+centro\\s+cirurgico") to "Farmácia Centro Cirúrgico",
                Regex("farmacia\\s+hospital\\s+santa\\s+catarina") to "Farmácia Hospital Santa Catarina",
                Regex("farmacia\\s+central") to "Farmácia Central",
                Regex("farmacia\\s+uti") to "Farmácia UTI",
                Regex("\\bsatelite\\b") to "Satélite",
                Regex("\\bcme\\b") to "CME"
            )
            var melhor: String? = null
            var melhorQtd = 0
            for ((padrao, nome) in conhecidos) {
                val qtd = padrao.findAll(semAcentoLower).count()
                if (qtd > melhorQtd) {
                    melhorQtd = qtd
                    melhor = nome
                }
            }
            setor = melhor
        }

        var data: String? = null
        val matchDataBaixa = Regex("(?i)data\\s+(?:da\\s+)?baixa\\s*:?\\s*(\\d{1,2})[/\\-.](\\d{1,2})[/\\-.](\\d{4})")
            .find(texto)

        if (matchDataBaixa != null) {
            val d = matchDataBaixa.groupValues[1].toInt()
            val m = matchDataBaixa.groupValues[2].toInt()
            val a = matchDataBaixa.groupValues[3].toInt()
            try {
                data = LocalDate.of(a, m, d).format(DateTimeFormatter.ofPattern("dd-MM-yyyy"))
            } catch (_: Exception) { }
        } else {
            val textoSemImpressao = texto.replace(
                Regex("(?i)impresso\\s+em\\s*:?\\s*\\d{1,2}[/\\-.]\\d{1,2}[/\\-.]\\d{4}"),
                ""
            )
            var maiorData: LocalDate? = null
            for (m in Regex("\\b(\\d{1,2})[/\\-.](\\d{1,2})[/\\-.](\\d{4})\\b").findAll(textoSemImpressao)) {
                val dia = m.groupValues[1].toInt()
                val mes = m.groupValues[2].toInt()
                val ano = m.groupValues[3].toInt()
                try {
                    val candidata = LocalDate.of(ano, mes, dia)
                    if (maiorData == null || candidata.isAfter(maiorData)) {
                        maiorData = candidata
                    }
                } catch (_: Exception) { }
            }
            if (maiorData != null) {
                data = maiorData.format(DateTimeFormatter.ofPattern("dd-MM-yyyy"))
            }
        }

        return CamposExtraidos(numero, setor, data, tipo)
    }

    fun montarNomeBase(numero: String?, setor: String, data: String): String {
        val setorFmt = formatarSetor(setor) ?: setor
        return if (!numero.isNullOrBlank()) "$numero $setorFmt $data" else "$setorFmt $data"
    }
}

package br.com.rodrigues.gestor

import java.math.BigDecimal
import java.text.Normalizer
import java.util.Locale

internal object Pix {
    fun chaveValida(chave: String) = chave.length <= 77 && chave.all { it.code in 33..126 } && (
        chave.matches(Regex("""[0-9]{11}|[0-9]{14}|\+[1-9][0-9]{7,14}""")) ||
        chave.matches(Regex("""[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}""")) ||
        chave.matches(Regex("""(?i)[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}""")))
    fun nome(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).uppercase(Locale.ROOT)
        .replace(Regex("""\p{M}+"""), "").replace(Regex("[^A-Z0-9 ]"), "").trim().take(25)
    private fun campo(id: String, s: String): String {
        require(s.length in 1..99)
        return id + s.length.toString().padStart(2,'0') + s
    }
    fun codigo(chave: String, titular: String, centavos: Long, pedido: String): String {
        require(chaveValida(chave) && nome(titular).isNotBlank() && centavos in 1..999999999999L)
        require(pedido.matches(Regex("[0-9]{1,25}")))
        val dados = campo("00","01") + campo("26",campo("00","br.gov.bcb.pix")+campo("01",chave)) +
            campo("52","0000") + campo("53","986") + campo("54",BigDecimal.valueOf(centavos,2).toPlainString()) +
            campo("58","BR") + campo("59",nome(titular)) + campo("60","CAMPO GRANDE") +
            campo("62",campo("05",pedido)) + "6304"
        var crc=65535
        for (c in dados) {
            crc = crc xor (c.code shl 8)
            repeat(8) { crc = (if (crc and 32768 != 0) (crc shl 1) xor 0x1021 else crc shl 1) and 65535 }
        }
        return dados + crc.toString(16).uppercase(Locale.ROOT).padStart(4,'0')
    }
}

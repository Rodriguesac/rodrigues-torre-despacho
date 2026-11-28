package br.com.rodrigues.gestor

import br.com.rodrigues.gestor.importacao.IfoodReceiptParser.Receipt
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import java.io.File
import java.util.Locale

internal const val site = "rodriguesacaiecia.web.app"
private val br = Locale("pt", "BR")
private fun valor(c: Long) = java.text.NumberFormat.getCurrencyInstance(br).format(java.math.BigDecimal.valueOf(c, 2)).replace('\u00a0',' ')
private fun ordem(nome: String): Int {
    val n = nome.lowercase(br)
    return when {
        n.startsWith("cobertura") -> 0
        n.contains("leite condensado") -> 1
        n.contains("leite em pó") || n.contains("composto") -> 2
        n.contains("ovomaltine") -> 3
        n.contains("paçoca") -> 4
        Regex("""\b(morango|banana|kiwi|uva|maçã|manga|abacaxi)\b""").containsMatchIn(n) -> 6
        else -> 5
    }
}
internal fun modelo(r: Receipt, observacao: String): String = buildString {
    appendLine("RODRIGUES AÇAÍ E CIA")
    appendLine("COMPROVANTE DE PEDIDO")
    appendLine(listOfNotNull(r.date, r.time).joinToString(" às "))
    appendLine("Feito via iFood | Pedido ${r.number.orEmpty()}")
    appendLine()
    appendLine("CLIENTE / ENTREGA")
    listOfNotNull(r.customer?.uppercase(br), r.address, r.phone?.let { "Tel.: $it" }).forEach { appendLine(it) }
    for (item in r.items) {
        appendLine()
        val produto = item.product
        val nome = produto.name.split(Regex("""\s+-\s+"""), limit=2)
        appendLine("%02d × %s".format(produto.quantity, nome.last().uppercase(br)))
        val recipiente = if (nome.size == 2) nome.first().replace(Regex("""(?i)\bde\s+"""), "").replace(Regex("""(?i)(\d)(ml)"""), "$1 $2").uppercase(br) else "Valor"
        appendLine("$recipiente    ${produto.cents?.let(::valor).orEmpty()}")
        val (gratis, pagos) = item.modifiers.filterNot { r.noDisposable && it.cents == 0L && it.name.contains("não preciso de colher", true) }.partition { it.cents == 0L }
        if (gratis.isNotEmpty()) appendLine("ACOMPANHAMENTOS")
        gratis.sortedBy { ordem(it.name) }.forEach { appendLine("• ${it.quantity} × ${it.name}") }
        if (pagos.isNotEmpty()) appendLine("ADICIONAIS")
        pagos.forEach { appendLine("${it.quantity} × +mais ${it.name}    ${it.cents?.let(::valor).orEmpty()}") }
    }
    if (r.noDisposable || observacao.isNotBlank()) {
        appendLine()
        appendLine("OBSERVAÇÃO")
        if (r.noDisposable) appendLine("NÃO ENVIAR DESCARTÁVEIS")
        if (observacao.isNotBlank()) appendLine(observacao)
    }
    appendLine()
    fun linha(label: String, cents: Long?) { cents?.let { appendLine("$label    ${valor(it)}") } }
    linha("Itens do pedido", r.itemSubtotal)
    linha("Taxa de entrega", r.deliveryFee)
    linha("Taxa de serviço", r.serviceFee)
    // A diferença usa os totais do consumidor, independentemente de quem financiou o cupom.
    if (r.itemSubtotal != null && r.deliveryFee != null && r.serviceFee != null && r.reportedSubtotal != null) {
        val desconto = r.itemSubtotal + r.deliveryFee + r.serviceFee - r.reportedSubtotal
        val cupons = listOfNotNull(r.ifoodCoupon, r.partnerCoupon, r.industryIncentive).sum()
        if (desconto > 0 && desconto == cupons) linha("Cupom", -desconto)
    }
    linha(if (r.paidOnline) "TOTAL PAGO" else "TOTAL DO PEDIDO", if (r.paidOnline) r.paidAmount else r.reportedSubtotal)
    r.paymentMethod?.let { appendLine(it.replace('_', ' ').uppercase(br) + if (r.paidOnline) " - PAGO VIA IFOOD" else "") }
    if (r.paidOnline) appendLine("NÃO COBRAR DO CLIENTE")
}.trimEnd()

internal fun gerarPdf(texto: String, destino: File, logo: ByteArray, pix: String? = null, centavos: Long = 0) {
    PDDocument().use { doc ->
        val largura = 80f * 72 / 25.4f
        val margem = 10f
        var y = 74f
        data class Linha(val texto: String, val y: Float, val fonte: PDType1Font, val tamanho: Float, val centro: Boolean, val direita: Boolean = false)
        val linhas = mutableListOf<Linha>()
        fun adicionar(s: String, centro: Boolean = false, destaque: Boolean = false, tamanho: Float = 9.5f) {
            if (s.isBlank()) { y += 6; return }
            val fonte = if (destaque) PDType1Font.HELVETICA_BOLD else PDType1Font.HELVETICA
            val imprimivel = s.map { c -> if (runCatching { fonte.encode(c.toString()) }.isSuccess) c else ' ' }.joinToString("")
            val colunas = imprimivel.split(Regex("""\s{3,}"""), limit=2)
            if (colunas.size == 2 && colunas.last().contains("R$")) {
                val (nome, preco) = colunas
                val usados = fonte.getStringWidth(nome + "  " + preco) * tamanho / 1000
                if (usados <= largura - 2*margem) {
                    linhas.add(Linha(nome,y,fonte,tamanho,false))
                    linhas.add(Linha(preco,y,fonte,tamanho,false,true))
                    y += tamanho + 3
                    return
                }
            }
            fun cabe(t: String) = fonte.getStringWidth(t) * tamanho / 1000 <= largura - 2*margem
            fun gravar(t: String) { linhas.add(Linha(t,y,fonte,tamanho,centro)); y += tamanho + 3 }
            var linha = ""
            for (palavra in imprimivel.trim().split(Regex("""\s+"""))) {
                val proxima = if (linha.isEmpty()) palavra else "$linha $palavra"
                if (cabe(proxima)) { linha = proxima; continue }
                if (linha.isNotEmpty()) gravar(linha)
                linha = ""
                for (letra in palavra) {
                    if (!cabe(linha + letra)) { gravar(linha); linha = "" }
                    linha += letra
                }
            }
            if (linha.isNotEmpty()) gravar(linha)
        }
        texto.lines().forEachIndexed { i,s ->
            adicionar(s, i < (if (texto.lineSequence().drop(1).firstOrNull()=="PEDIDO VIA WHATSAPP") 2 else 4), i < 2 || s == s.uppercase(br) || s.startsWith("TOTAL "), if (i == 0) 14f else 9.5f)
        }
        y += 8
        val posPix = if (pix != null) {
            adicionar("PAGAR COM PIX", true, true, 12f)
            adicionar("Valor: " + valor(centavos), true)
            val topo = y
            y += 124f
            topo
        } else 0f
        adicionar("PEÇA NOVAMENTE PELO SITE", true, true)
        val inicioQr = y
        y += 60
        adicionar(site, true)
        adicionar("Obrigado pela preferência!", true)
        adicionar("COMPROVANTE NÃO FISCAL", true, true, 8f)
        val altura = y + margem
        require(altura < 14400) { "Cupom excede a altura suportada." }
        val page = PDPage(PDRectangle(largura, altura))
        doc.addPage(page)
        PDPageContentStream(doc,page).use { out ->
            val imagem = com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject.createFromByteArray(doc,logo,"Rodrigues")
            out.drawImage(imagem,(largura-58)/2,altura-63,58f,58f)
            for (l in linhas) {
                val medida = l.fonte.getStringWidth(l.texto)*l.tamanho/1000
                val x = when {
                    l.direita -> largura - margem - medida
                    l.centro -> (largura - medida)/2
                    else -> margem
                }
                out.beginText(); out.setFont(l.fonte,l.tamanho)
                out.newLineAtOffset(x, altura-l.y); out.showText(l.texto); out.endText()
            }
            fun desenharQr(conteudo: String, tamanho: Float, topo: Float) {
            val qr = QRCodeWriter().encode(conteudo,BarcodeFormat.QR_CODE,1,1)
            val passo = tamanho/qr.width
            for (a in 0 until qr.width) for (b in 0 until qr.height) if (qr[a,b])
                out.addRect((largura-tamanho)/2+a*passo,altura-topo-(b+1)*passo,passo,passo)
            out.fill()
            }
            if (pix != null) desenharQr(pix,116f,posPix)
            desenharQr("https://$site",56f,inicioQr)
        }
        doc.save(destino)
    }
}

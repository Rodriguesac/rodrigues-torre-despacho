package br.com.rodrigues.gestor.importacao

import java.text.Normalizer
import java.math.BigDecimal

/** Interpreta mensagens locais. Preços só entram quando há uma cotação explícita da loja. */
internal object Conversa {
    private fun normal(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "")
    private val cab = Regex("""^(?:\[?(?:\d{1,2}/){1,2}\d{1,4},?\s+\d{1,2}:\d{2}(?::\d{2})?\]?\s*(?:-\s*)?)([^:]+):\s*(.*)$""")
    private val volume = Regex("""\b(\d{2,4})\s*ml\b""")
    private val bases = Regex("""\b(origem|polpanorte|casadinho|cupuacu)\b""")
    private val quant = Regex("""\b(\d{1,2}|um|uma|dois|duas|tres|quatro)\s+(?:copos?|garrafas?|marmitas?)\b|\b(?:vou querer|quero)\s+(\d{1,2})\b""")
    private val tabela = Regex("""^(\d{2,4})\s*(?:ml)?\s*(?:e|:|-|por)?\s*(?:r\$\s*)?(\d{1,3}(?:[.,]\d{1,2})?)$""")
    private val ingredientes = listOf("Cobertura de chocolate","Cobertura de morango","Leite condensado","Leite em pó","Composto lácteo","Ovomaltine","Paçoca","Confete","Amendoim","Cereal","Granola","Nutella","Bis branco","Bis preto","Bis","Chocolate branco","Chocolate ao leite","Gotas de chocolate","Chocoball","Morango","Banana","Uva verde","Uva","Maçã","Kiwi","Manga","Abacaxi")
    private val sabores = ingredientes.associateBy(::normal) + mapOf("ovo maltine" to "Ovomaltine","pacoquinha" to "Paçoca")
    private val saboresRe = Regex(sabores.keys.sortedByDescending { it.length }.joinToString("|") { "\\b"+Regex.escape(it)+"\\b" })
    private val frutas = ingredientes.dropWhile { it!="Morango" }.toSet()
    private fun ordem(s: String) = when {
        s.startsWith("Cobertura") -> 0
        s=="Leite condensado" -> 1
        s=="Leite em pó" || s=="Composto lácteo" -> 2
        s=="Ovomaltine" -> 3
        s=="Paçoca" -> 4
        s in frutas -> 6
        else -> 5
    }
    private data class Msg(val autor:String, val linhas:MutableList<String>)
    private data class Copo(val base:String?, val ml:String?, val sabores:List<String>, val notas:List<String>)
    fun montar(texto:String):String {
        val mensagens=mutableListOf<Msg>()
        for (raw in texto.replace("\u200e","").lines()) {
            val l=raw.trim()
            val h=cab.matchEntire(l)
            if (h!=null) mensagens.add(Msg(h.groupValues[1],mutableListOf(h.groupValues[2])))
            else if (l.isEmpty() && mensagens.lastOrNull()?.autor=="") mensagens.add(Msg("",mutableListOf()))
            else if (l.isNotEmpty()) {
                if (mensagens.isEmpty()) mensagens.add(Msg("",mutableListOf()))
                mensagens.last().linhas.add(l)
            }
        }
        var nome:String?=null
        val end=mutableListOf<String>()
        val entrega=linkedSetOf<String>()
        val pagamentos=linkedSetOf<String>()
        val pendencias=linkedSetOf<String>()
        val extras=mutableListOf<String>()
        val precos=mutableMapOf<Pair<String,String>,BigDecimal>()
        val pessoas=linkedSetOf<String>()
        val copos=mutableListOf<Copo>()
        var base:String?=null
        var ml:String?=null
        var qtd:Int?=null
        var tel:String?=null
        for (m in mensagens) {
            val loja=Regex("""rodrigues.*acai|^loja$|^atendente$|^voce$""").containsMatchIn(normal(m.autor))
            if (loja) {
                var cotacao:String?=null
                for (l in m.linhas) {
                    val n=normal(l)
                    bases.matchEntire(n.removePrefix("acai ").trim())?.let { cotacao=it.value }
                    tabela.matchEntire(n)?.let {
                        val b=cotacao
                        if(b!=null) precos[b to it.groupValues[1]]=BigDecimal(it.groupValues[2].replace(',','.'))
                    }
                }
                continue
            }
            if(m.autor.isNotBlank()) pessoas.add(m.autor)
            if(m.autor.matches(Regex("""[+\d][\d ()-]{7,}"""))) tel=m.autor
            var saboresCopo=mutableListOf<String>()
            var notas=mutableListOf<String>()
            fun fechar() {
                if(saboresCopo.isEmpty() && notas.isEmpty()) return
                if(saboresCopo.distinct().size<saboresCopo.size) pendencias.add("Confirmar ingrediente repetido no item ${copos.size+1}.")
                copos.add(Copo(base,ml,saboresCopo.distinct(),notas.toList()))
                saboresCopo=mutableListOf(); notas=mutableListOf()
            }
            for (l in m.linhas) {
                val n=normal(l)
                if(n.isBlank()) continue
                val cliente=Regex("""(?i)^(?:(?:o |meu )?nome\s*(?:é|e|:)|cliente\s*:)\s*(.+)$""").find(l)
                if(cliente!=null) { nome=cliente.groupValues[1]; continue }
                if(Regex("""^(rua|r\.|avenida|av\.|travessa|endereco|referencia|bairro|complemento)\b|\b(maps|portao|no muro|localizacao)\b""").containsMatchIn(n)) { end.add(l); continue }
                if(Regex("""^(?:taxa|frete|retirada|vou retirar|vou buscar|entrega gr[aá]tis|sem taxa)\b""").containsMatchIn(n)) { entrega.add(l); continue }
                if(Regex("""\b(pix|dinheiro|debito|credito|cartao)\b""").containsMatchIn(n)) {
                    pagamentos.add(l)
                    if(!volume.containsMatchIn(n) && !saboresRe.containsMatchIn(n)) continue
                }
                if(n.endsWith("?") || Regex("""\b(ne|quanto custa)\s*[?!.,]*$""").containsMatchIn(n)) continue
                val medida=volume.find(n)?.groupValues?.get(1)
                val tipo=bases.find(n)?.value
                if ((medida!=null || tipo!=null || Regex("""^(?:copo|item)\s*\d+\s*[:\-]""").containsMatchIn(n)) && saboresCopo.isNotEmpty()) fechar()
                if(medida!=null) ml=medida
                if(tipo!=null) base=tipo
                val q=quant.find(n)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }
                if(q!=null) qtd=q.toIntOrNull() ?: mapOf("um" to 1,"uma" to 1,"dois" to 2,"duas" to 2,"tres" to 3,"quatro" to 4)[q]
                val encontrados=saboresRe.findAll(n).map { sabores.getValue(it.value) }.toList()
                if(Regex("""\b(sem|tirar|tira|nao|troca|extra|adicional|mais|dobro|colher|cobrar)\b""").containsMatchIn(n)) notas.add(l)
                else if(encontrados.isNotEmpty()) {
                    saboresCopo.addAll(encontrados)
                    val sobra=saboresRe.replace(n,"").replace(Regex("""\b(e|com|quero|de|acai|origem|polpanorte|copo|ml)\b|[0-9\s.,:+-]"""),"")
                    if(sobra.isNotEmpty()) notas.add(l)
                } else if(medida==null && tipo==null && q==null && n !in setOf("isso","ok","desculpe","oi","ola","obrigado","obrigada")) extras.add(l)
            }
            fechar()
        }
        if(copos.isEmpty() && (base!=null || ml!=null)) copos.add(Copo(base,ml,emptyList(),emptyList()))
        if(qtd!=null && qtd!=copos.size) pendencias.add("Quantidade mencionada: $qtd. Conferir a divisão dos itens.")
        if(pessoas.size>1) pendencias.add("Há mais de um remetente. Conferir quais mensagens pertencem ao pedido.")
        fun dinheiro(v:BigDecimal)="R$ "+v.setScale(2).toPlainString().replace('.',',')
        var subtotal=BigDecimal.ZERO
        var completo=copos.isNotEmpty() && (qtd==null || qtd==copos.size)
        return buildString {
            appendLine("RODRIGUES AÇAÍ E CIA"); appendLine("PEDIDO VIA WHATSAPP"); appendLine()
            appendLine("CLIENTE / ENTREGA")
            appendLine(nome ?: pessoas.singleOrNull()?.takeUnless { it==tel } ?: "Nome: a confirmar")
            tel?.let { appendLine("Tel.: $it") }
            if(end.isEmpty()) appendLine("Endereço ou retirada: a confirmar") else end.forEach { appendLine(it) }
            for((i,c) in copos.withIndex()) {
                appendLine(); appendLine("ITEM ${i+1}")
                appendLine("Base: ${c.base?.replaceFirstChar { it.uppercase() } ?: "a confirmar"} | Volume: ${c.ml?.plus(" ml") ?: "a confirmar"}")
                c.sabores.sortedBy(::ordem).forEach { appendLine("• $it") }
                c.notas.forEach { appendLine("Obs.: $it") }
                val preco=precos[c.base to c.ml]
                if(preco!=null) { appendLine("Valor da base    "+dinheiro(preco)); subtotal+=preco } else completo=false
            }
            if(completo) appendLine("Subtotal das bases    "+dinheiro(subtotal))
            if(extras.isNotEmpty()) { appendLine(); appendLine("OUTRAS MENSAGENS DO CLIENTE"); extras.forEach { appendLine(it) } }
            appendLine(); appendLine("Pagamento: "+pagamentos.joinToString(" / ").ifEmpty { "a confirmar" })
            appendLine("Entrega / taxa: "+entrega.joinToString(" / ").ifEmpty { "a confirmar" })
            if(copos.isEmpty()) pendencias.add("Conferir os produtos na conversa.")
            if(pendencias.isNotEmpty()) { appendLine(); appendLine("CONFERIR"); pendencias.forEach { appendLine(it) } }
        }.trimEnd()
    }
}

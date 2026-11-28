package br.com.rodrigues.gestor.importacao

/**
 * Leitor do texto extraído de cupons iFood. Não executa OCR nem confirma pagamento.
 * Valores em centavos; campos ausentes permanecem nulos.
 */
object IfoodReceiptParser {
    data class Line(val quantity: Int, val name: String, val cents: Long?, val modifier: Boolean)
    data class Item(val product: Line, val modifiers: List<Line>)
    data class Receipt(
        val number: String?, val customer: String?, val phone: String?, val address: String?,
        val date: String?, val time: String?, val items: List<Item>, val itemSubtotal: Long?,
        val deliveryFee: Long?, val serviceFee: Long?, val reportedSubtotal: Long?,
        val ifoodCoupon: Long?, val partnerCoupon: Long?, val industryIncentive: Long?,
        val paymentMethod: String?, val paidAmount: Long?, val paidOnline: Boolean,
        val noDisposable: Boolean, val warnings: List<String>
    )
    private val money = Regex("""R\$\s*([\d.]+,\d{2})""")
    private val row = Regex("""^(\d+)(?:\s+(.*))?$""")
    private fun cents(s: String): Long? =
        money.find(s)?.groupValues?.get(1)?.replace(".", "")?.replace(",", "")?.toLongOrNull()

    fun parse(text: String): Receipt {
        val lines = text.replace('\u00a0', ' ').lineSequence().map { it.trim() }
            .filter { it.isNotEmpty() }.toList()
        fun field(label: String) = lines.firstOrNull { it.startsWith(label, true) }
            ?.substringAfter(':')?.trim()?.takeIf { it.isNotEmpty() }
        fun section(start: String, end: String): String? {
            val a = lines.indexOfFirst { it.equals(start, true) }
            if (a < 0) return null
            val b = (a + 1 until lines.size).firstOrNull { lines[it].equals(end, true) } ?: return null
            return lines.subList(a + 1, b).joinToString(" ").takeIf { it.isNotBlank() }
        }
        val warnings = mutableListOf<String>()
        val number = Regex("""(?im)^\s*Pedido\s+(\d+)\s*$""").find(text)?.groupValues?.get(1)
        val customer = field("Nome:")
        val localizer = field("Localizador:")
        val phone = field("Telefone:")?.let {
            if (localizer.isNullOrBlank() || it.replace(Regex("""\D"""), "").endsWith(localizer.replace(Regex("""\D"""), ""))) it
            else "$it $localizer"
        }
        val address = section("Endereço de entrega", "Informações do pedido")
        val start = lines.indexOfFirst { it.equals("Itens do pedido", true) }
        val end = if (start >= 0) (start + 1 until lines.size).firstOrNull {
            lines[it].equals("Itens do pedido", true) || lines[it].startsWith("Itens do pedido R$", true)
                || lines[it].startsWith("Itens do pedido", true) && cents(lines[it]) != null
        } ?: -1 else -1
        val noDisposable = Regex("""não\s+enviar\s+descartáveis""", RegexOption.IGNORE_CASE).containsMatchIn(lines.joinToString(" "))
        val items = mutableListOf<Item>()
        var quantity: Int? = null
        val parts = mutableListOf<String>()
        fun flush() {
            val q = quantity ?: return
            val full = parts.joinToString(" ")
            val price = cents(full)
            val clean = money.replace(full, "").replace(
                Regex("""não\s+enviar\s+descartáveis\s+para\s+este\s+pedido""", RegexOption.IGNORE_CASE), ""
            ).replace(Regex("""\s+"""), " ").trim()
            val modifier = clean.startsWith("+")
            val name = clean.removePrefix("+").trim()
            if (name.isEmpty() || price == null || money.findAll(full).count() != 1 || q <= 0)
                warnings.add("Linha de item incompleta ou ambígua; revisar.")
            if (name.isNotEmpty()) {
                val item = Line(q, name, price, modifier)
                if (!modifier) items.add(Item(item, emptyList()))
                else if (items.isEmpty()) warnings.add("Complemento sem produto; revisar.")
                else items[items.lastIndex] = items.last().let { it.copy(modifiers = it.modifiers + item) }
            }
            quantity = null
            parts.clear()
        }
        if (start >= 0 && end > start) {
            for (line in lines.subList(start + 1, end)) {
                val match = row.matchEntire(line)
                if (match != null) {
                    flush()
                    quantity = match.groupValues[1].toIntOrNull()
                    parts.add(match.groupValues[2])
                } else if (quantity != null) parts.add(line)
            }
            flush()
        } else warnings.add("Tabela de itens não reconhecida.")
        val totals = if (end >= 0) lines.drop(end) else emptyList()
        fun total(label: String): Long? {
            val i = totals.indexOfFirst { it.startsWith(label, true) }
            if (i < 0) return null
            return cents(totals[i]) ?: totals.getOrNull(i + 1)?.takeIf { it.startsWith("R$") }?.let(::cents)
        }
        fun coupon(label: String): Long? {
            val i = totals.indexOfFirst { it.equals(label, true) }
            if (i < 0) return null
            val next = totals.drop(i + 1).takeWhile {
                !it.startsWith("Cupom do", true) && !it.startsWith("Incentivo da", true) && !it.startsWith("Pago pelo", true)
            }.take(3)
            return next.firstNotNullOfOrNull(::cents)
        }
        val subtotal = total("Subtotal")
        val payIndex = totals.indexOfFirst { it.equals("Forma de pagamento", true) }
        val payment = if (payIndex >= 0) totals.drop(payIndex + 1)
            .takeWhile { !it.startsWith("Observação", true) }.joinToString(" ") else ""
        val paymentMethod = money.replace(payment, "").trim().takeIf { it.isNotEmpty() }
        val paidOnline = Regex("""pedido\s+pago\s+(?:online|pelo\s+ifood)|não\s+cobrar\s+do\s+cliente""",
            RegexOption.IGNORE_CASE).containsMatchIn(lines.joinToString(" "))
        if (number == null || customer == null || items.isEmpty()) warnings.add("Dados essenciais ausentes; revisar antes de confirmar.")
        if (paidOnline && cents(payment) == null) warnings.add("Pagamento online sem valor identificado.")
        if (money.findAll(payment).count() > 1) warnings.add("Mais de uma forma de pagamento; revisar manualmente.")
        return Receipt(number, customer, phone, address, field("Data:"), field("Hora:"),
            items, total("Itens do pedido"), total("Taxa de entrega"), total("Taxa de serviço"),
            subtotal, coupon("Cupom do iFood"), coupon("Cupom do Parceiro"), total("Incentivo da Industria"),
            paymentMethod, cents(payment), paidOnline, noDisposable, warnings)
    }
}

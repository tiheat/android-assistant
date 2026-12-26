package com.tiago.androidassistant.observability

/** [Telemetry] de teste: guarda spans (em árvore), eventos e erros, sem SDK. */
class RecordingTelemetry : Telemetry {
    class Span(val op: SpanOp, val parent: Span?) : TelemetrySpan {
        val attrs = LinkedHashMap<String, Any>()
        val children = mutableListOf<Span>()
        var status: SpanResult? = null

        override fun child(op: SpanOp): TelemetrySpan = Span(op, this).also { children += it }
        override fun set(attr: Attr, value: Enum<*>) {
            attrs[attr.key] = value.code
        }

        override fun set(attr: Attr, value: Long) {
            attrs[attr.key] = value
        }

        override fun set(attr: Attr, value: Boolean) {
            attrs[attr.key] = value
        }

        override fun finish(status: SpanResult) {
            if (this.status == null) this.status = status
        }

        operator fun get(attr: Attr): Any? = attrs[attr.key]
        fun all(op: SpanOp): List<Span> = children.filter { it.op == op }
        fun one(op: SpanOp): Span = all(op).single()
        fun descendants(): List<Span> = children.flatMap { listOf(it) + it.descendants() }
    }

    val transactions = mutableListOf<Span>()
    val events = mutableListOf<Pair<TelemetryEvent, TelemetryAttrs>>()
    val errors = mutableListOf<Pair<ErrorCategory, Throwable>>()

    override fun startTransaction(op: SpanOp): TelemetrySpan = Span(op, null).also { transactions += it }

    override fun event(event: TelemetryEvent, attrs: TelemetryAttrs) {
        events += event to attrs
    }

    override fun error(category: ErrorCategory, error: Throwable) {
        errors += category to error
    }

    fun turns(): List<Span> = transactions.filter { it.op == SpanOp.VOICE_TURN }
    fun eventsOf(event: TelemetryEvent): List<TelemetryAttrs> = events.filter { it.first == event }.map { it.second }

    /** Todos os valores enviados (atributos de spans e de eventos), para checar privacidade. */
    fun allValues(): List<Any> =
        transactions.flatMap { tx -> (listOf(tx) + tx.descendants()).flatMap { it.attrs.values } } +
            events.flatMap { it.second.values.values }
}

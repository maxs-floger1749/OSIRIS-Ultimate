package com.osiris.ultimate

import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Bounded, dependency-free CSV analysis. Input is data only: no formulas,
 * macros, links, or embedded instructions are evaluated.
 */
object CsvAnalyzer {
    const val MAX_INPUT_CHARS = 512 * 1024
    const val MAX_ROWS = 100_000
    private const val MAX_COLUMNS = 200
    private const val MAX_CELL_CHARS = 16_384

    data class ColumnReport(
        val name: String,
        val kind: String,
        val count: Int,
        val missing: Int,
        val min: Double? = null,
        val max: Double? = null,
        val mean: Double? = null,
        val median: Double? = null,
        val sampleStdDev: Double? = null,
        val unique: Int? = null,
        val topValues: List<Pair<String, Int>> = emptyList()
    )

    data class Report(
        val sourceName: String,
        val rowCount: Int,
        val columns: List<ColumnReport>
    ) {
        fun toDisplayText(): String = buildString {
            appendLine("Анализ CSV: $sourceName")
            appendLine("Строк: $rowCount • Столбцов: ${columns.size}")
            columns.forEach { column ->
                appendLine()
                appendLine("• ${column.name} — ${if (column.kind == "numeric") "числовой" else "категориальный"}")
                appendLine("  Значений: ${column.count} • Пустых: ${column.missing}")
                if (column.kind == "numeric") {
                    appendLine("  Мин.: ${fmt(column.min!!)} • Макс.: ${fmt(column.max!!)}")
                    appendLine("  Среднее: ${fmt(column.mean!!)} • Медиана: ${fmt(column.median!!)}")
                    column.sampleStdDev?.let { appendLine("  Станд. отклонение: ${fmt(it)}") }
                } else {
                    appendLine("  Уникальных: ${column.unique}")
                    column.topValues.take(5).forEach { (value, count) ->
                        appendLine("  «${value.take(80)}» — $count")
                    }
                }
            }
            appendLine()
            append("Примечание: содержимое CSV рассматривается только как данные; формулы не выполняются.")
        }

        private fun fmt(value: Double): String =
            String.format(Locale.ROOT, "%.3f", value)
    }

    fun analyze(sourceName: String, csv: String): Report {
        require(csv.isNotBlank()) { "CSV-файл пуст" }
        require(csv.length <= MAX_INPUT_CHARS) { "CSV превышает лимит 512 КиБ" }
        val normalizedCsv = csv.removePrefix("\uFEFF")
        val delimiter = detectDelimiter(normalizedCsv)
        val rows = parse(normalizedCsv, delimiter)
        require(rows.isNotEmpty()) { "CSV должен содержать строку заголовков" }
        val headers = rows.first().mapIndexed { index, value ->
            val trimmed = value.trim()
            if (index == 0) trimmed.removePrefix("\uFEFF") else trimmed
        }
        require(headers.isNotEmpty() && headers.size <= MAX_COLUMNS) { "Недопустимое число столбцов" }
        require(headers.all { it.isNotEmpty() }) { "Названия столбцов не должны быть пустыми" }
        require(headers.distinct().size == headers.size) { "Названия столбцов должны быть уникальными" }

        val dataRows = rows.drop(1)
        require(dataRows.size <= MAX_ROWS) { "CSV превышает лимит $MAX_ROWS строк" }
        require(dataRows.all { it.size <= headers.size }) { "В строке больше значений, чем в заголовке" }

        val columns = headers.mapIndexed { index, name ->
            val values = dataRows.map { it.getOrNull(index)?.trim().orEmpty() }
            val present = values.filter { it.isNotEmpty() }
            val numbers = present.mapNotNull(::parseNumber)
            if (present.isNotEmpty() && numbers.size == present.size) {
                val sorted = numbers.sorted()
                // Normalize before aggregation so large, finite values do not
                // overflow intermediate sums or squared deviations.
                val scale = numbers.maxOf { abs(it) }
                val normalized = if (scale == 0.0) numbers.map { 0.0 } else numbers.map { it / scale }
                val normalizedMean = normalized.average()
                val avg = normalizedMean * scale
                val variance = if (numbers.size > 1) {
                    normalized.sumOf { (it - normalizedMean) * (it - normalizedMean) } / (numbers.size - 1)
                } else null
                ColumnReport(
                    name = name,
                    kind = "numeric",
                    count = present.size,
                    missing = values.size - present.size,
                    min = sorted.first(),
                    max = sorted.last(),
                    mean = avg,
                    median = if (sorted.size % 2 == 1) sorted[sorted.size / 2]
                    else sorted[sorted.size / 2 - 1] / 2.0 + sorted[sorted.size / 2] / 2.0,
                    sampleStdDev = variance?.let { (scale * sqrt(it)).takeIf { value -> value.isFinite() } }
                )
            } else {
                val counts = present.groupingBy { it }.eachCount()
                ColumnReport(
                    name = name,
                    kind = "categorical",
                    count = present.size,
                    missing = values.size - present.size,
                    unique = counts.size,
                    topValues = counts.entries.sortedWith(
                        compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }
                    ).take(10).map { it.key to it.value }
                )
            }
        }
        return Report(sourceName.take(128), dataRows.size, columns)
    }

    private fun parseNumber(value: String): Double? =
        value.replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }

    private fun detectDelimiter(csv: String): Char {
        val counts = mutableMapOf(',' to 0, ';' to 0, '\t' to 0, '|' to 0)
        var quoted = false
        var index = 0
        while (index < csv.length) {
            val ch = csv[index]
            if (ch == '"') {
                if (quoted && index + 1 < csv.length && csv[index + 1] == '"') {
                    index++
                } else {
                    quoted = !quoted
                }
            } else if (ch == '\n' || ch == '\r') {
                break
            } else if (!quoted && counts.containsKey(ch)) {
                counts[ch] = counts.getValue(ch) + 1
            }
            index++
        }
        return counts.maxByOrNull { it.value }?.takeIf { it.value > 0 }?.key ?: ','
    }

    /** Small RFC-4180-style parser with strict quote handling and cell bounds. */
    private fun parse(csv: String, delimiter: Char): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var afterQuote = false
        var index = 0

        fun finishCell() {
            row.add(cell.toString())
            require(row.size <= MAX_COLUMNS) { "Слишком много столбцов" }
            cell.setLength(0)
            afterQuote = false
        }
        fun finishRow() {
            finishCell()
            if (row.size > 1 || row.any { it.isNotEmpty() } || rows.isEmpty()) rows.add(row)
            require(rows.size <= MAX_ROWS + 1) { "CSV превышает лимит $MAX_ROWS строк" }
            row = mutableListOf()
        }

        while (index < csv.length) {
            val ch = csv[index]
            if (quoted) {
                when {
                    ch == '"' && index + 1 < csv.length && csv[index + 1] == '"' -> {
                        cell.append('"'); index++
                    }
                    ch == '"' -> { quoted = false; afterQuote = true }
                    else -> cell.append(ch)
                }
            } else {
                when {
                    afterQuote && ch != delimiter && ch != '\r' && ch != '\n' && !ch.isWhitespace() ->
                        throw IllegalArgumentException("Лишние символы после закрывающей кавычки")
                    ch == '"' && cell.isEmpty() && !afterQuote -> quoted = true
                    ch == '"' -> throw IllegalArgumentException("Кавычка внутри некавыченного поля CSV")
                    ch == delimiter -> finishCell()
                    ch == '\n' -> finishRow()
                    ch == '\r' -> {
                        if (index + 1 < csv.length && csv[index + 1] == '\n') index++
                        finishRow()
                    }
                    else -> cell.append(ch)
                }
            }
            require(cell.length <= MAX_CELL_CHARS) { "Ячейка CSV слишком длинная" }
            index++
        }
        require(!quoted) { "Незакрытая кавычка в CSV" }
        if (cell.isNotEmpty() || row.isNotEmpty()) finishRow()
        return rows
    }
}

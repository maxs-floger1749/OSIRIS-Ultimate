package com.osiris.ultimate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CsvAnalyzerTest {
    @Test
    fun analyzesNumericAndCategoricalColumnsIncludingMissingValues() {
        val report = CsvAnalyzer.analyze(
            "sample.csv",
            "amount;group\n10;red\n20;blue\n;red\n"
        )
        assertEquals(3, report.rowCount)
        assertEquals("numeric", report.columns[0].kind)
        assertEquals(1, report.columns[0].missing)
        assertEquals(15.0, report.columns[0].mean!!, 0.0001)
        assertEquals("categorical", report.columns[1].kind)
        assertEquals(2, report.columns[1].unique)
        assertEquals("red", report.columns[1].topValues.first().first)
    }

    @Test
    fun mixedValuesAreCategoricalAndQuotedCellsAreParsed() {
        val report = CsvAnalyzer.analyze(
            "quoted.csv",
            "name,value\r\n\"Alice, A\",12\r\nBob,not-a-number\r\n"
        )
        assertEquals(2, report.rowCount)
        assertEquals("Alice, A", report.columns[0].topValues.first().first)
        assertEquals("categorical", report.columns[1].kind)
    }

    @Test
    fun ignoresUtf8BomAndDoesNotGuessDelimiterInsideQuotedHeader() {
        val report = CsvAnalyzer.analyze(
            "bom.csv",
            "\uFEFF\"name, label\";value\n\"North, West\";2"
        )
        assertEquals("name, label", report.columns[0].name)
        assertEquals("North, West", report.columns[0].topValues.first().first)
        assertEquals("numeric", report.columns[1].kind)
    }

    @Test
    fun computesFiniteStatisticsForLargeFiniteNumbers() {
        val report = CsvAnalyzer.analyze("large-values.csv", "amount\n1e308\n1.1e308")
        val column = report.columns.single()
        assertEquals("numeric", column.kind)
        assertTrue(column.mean!!.isFinite())
        assertTrue(column.median!!.isFinite())
        assertTrue(column.sampleStdDev!!.isFinite())
        assertTrue(column.mean!! > 1.0e308)
        assertTrue(column.mean!! < 1.1e308)
    }

    @Test
    fun rejectsEmptyDuplicateAndOversizedInput() {
        assertThrows(IllegalArgumentException::class.java) {
            CsvAnalyzer.analyze("empty.csv", "  ")
        }
        assertThrows(IllegalArgumentException::class.java) {
            CsvAnalyzer.analyze("duplicate.csv", "a,a\n1,2")
        }
        assertThrows(IllegalArgumentException::class.java) {
            CsvAnalyzer.analyze("large.csv", "a\n" + "x".repeat(CsvAnalyzer.MAX_INPUT_CHARS))
        }
    }

    @Test
    fun countsDelimitedBlankRowsAsMissingValues() {
        val report = CsvAnalyzer.analyze("blank.csv", "name,score\\n,\\nAlice,\\n")
        assertEquals(2, report.rowCount)
        assertEquals(2, report.columns.first { it.name == "score" }.missing)
    }

    @Test
    fun rejectsQuoteInsideUnquotedField() {
        assertThrows(IllegalArgumentException::class.java) {
            CsvAnalyzer.analyze("bad.csv", "name,value\nAl\"ice,2")
        }
    }

    @Test
    fun rejectsMalformedQuotesAndTooManyCells() {
        assertThrows(IllegalArgumentException::class.java) {
            CsvAnalyzer.analyze("bad.csv", "a,b\n\"unterminated,2")
        }
        assertThrows(IllegalArgumentException::class.java) {
            CsvAnalyzer.analyze("bad.csv", "a,b\n\"closed\"oops,2")
        }
        assertTrue(CsvAnalyzer.analyze("ok.csv", "a\n1").columns.isNotEmpty())
    }
}

package com.example.academic

import com.example.document.model.SheetModel
import com.example.document.model.SpreadsheetModel
import com.example.document.xlsx.XlsxEngine
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class DataLabTest {
    @Test fun pairedDataAndMissingValues() {
        val data=Dataset.csv("x,y,label\r\n1,5,\"a,b\"\r\n2,3,é\r\n3,1,د\r\n,99,é")
        val stats=data.summary(0,1)
        assertEquals(listOf(3,1,2.0,2.0,1.0,1.0,3.0),stats.metrics.take(7))
        assertEquals(-1.0,stats.metrics[7]!!.toDouble(),1e-9)
        assertEquals(3,stats.histogram.sumOf { it.second })
        assertEquals(3,stats.pairs.size)
        assertEquals("é" to 2,data.summary(2,1).frequencies.first())
        assertTrue(data.summary(2,1).pairs.isEmpty())
        assertEquals("a,b",data.rows.first().last())
    }

    @Test fun noSpuriousStatistics() {
        assertNull(Dataset.csv("x;y\n1;1,2\n1;2,4").summary(0,1).metrics[7])
        assertNull(Dataset.csv("x\n4").summary(0,0).metrics[4])
        listOf("x,x\n1,2","x,y\n1","x\n\"unclosed","x\n"+"x".repeat(4001)).forEach {
            assertTrue(runCatching { Dataset.csv(it) }.isFailure)
        }
        assertTrue(runCatching { ByteArray(20).inputStream().limited(12) }.isFailure)
    }

    @Test fun xlsxRoundTrip() {
        val file=File.createTempFile("study-sheet",".xlsx")
        try {
            XlsxEngine().generateXlsx(SpreadsheetModel("Study",listOf(
                SheetModel("Observations",listOf("a","b"),listOf(listOf(1,3),listOf(2,6)))
            )),file)
            val data=Dataset.xlsx(file)
            assertEquals(listOf("a","b"),data.header)
            assertEquals(1.0,data.summary(0,1).metrics[7]!!.toDouble(),1e-9)
        } finally { file.delete() }
    }
}

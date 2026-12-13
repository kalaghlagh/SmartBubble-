package com.example.academic

import com.example.agent.files.OfficeBlock
import com.example.agent.files.OoxmlReader
import java.io.File
import kotlin.math.sqrt

data class DataSummary(
    val metrics: List<Number?>, val frequencies: List<Pair<String,Int>>,
    val histogram: List<Pair<String,Int>>, val pairs: List<Pair<Double,Double>>
)

class Dataset private constructor(val header: List<String>,val rows: List<List<String>>) {
    private fun String.number() = replace(',','.').toDoubleOrNull()?.takeIf { it.isFinite() && kotlin.math.abs(it) <= 1e100 }

    fun summary(column: Int, other: Int): DataSummary {
        val all = rows.map { it[column] }.filterNot(String::isBlank)
        val counts = all.groupingBy { it }.eachCount().toList().sortedByDescending { it.second }
        val numeric = all.mapNotNull { it.number() }.sorted()
        val n = numeric.size
        val categorical = DataSummary(listOf(all.size,rows.size-all.size),counts,emptyList(),emptyList())
        if (n == 0 || n != all.size) return categorical
        val mean = numeric.average()
        val sd = if (n < 2) null else sqrt(numeric.sumOf { (it-mean)*(it-mean) }/(n-1))
        val paired = if (rows.any { it[other].isNotBlank() && it[other].number()==null }) emptyList() else
            rows.mapNotNull { r -> r[column].number()?.let { x -> r[other].number()?.let { y -> x to y } } }
        val xMean = paired.map { it.first }.average()
        val yMean = paired.map { it.second }.average()
        val dx = sqrt(paired.sumOf { (it.first-xMean)*(it.first-xMean) })
        val dy = sqrt(paired.sumOf { (it.second-yMean)*(it.second-yMean) })
        val r = if (dx==0.0 || dy==0.0) null else
            (paired.sumOf { (x,y) -> (x-xMean)*(y-yMean) } / dx / dy).coerceIn(-1.0,1.0)
        val min = numeric.first()
        val max = numeric.last()
        val bins = IntArray(if (max == min) 1 else sqrt(n.toDouble()).toInt().coerceIn(2,20))
        numeric.forEach { bins[if (max==min) 0 else (((it-min)/(max-min))*bins.size).toInt().coerceIn(bins.indices)]++ }
        val median = (numeric[(n-1)/2]+numeric[n/2])/2
        return DataSummary(listOf(n,rows.size-n,mean,median,sd,min,max,r,paired.size),counts,
            bins.mapIndexed { i,count -> "≥ "+String.format(java.util.Locale.ROOT,"%.5g",min+(max-min)*i/bins.size) to count },paired)
    }

    companion object {
        private fun validate(rows: List<List<String>>): Dataset {
            require(rows.size in 2..5001)
            val header = rows.first().map { it.trim() }
            require(header.size in 1..60 && header.distinct().size==header.size && header.none(String::isBlank))
            require(rows.all { row -> row.size==header.size && row.all { it.length<=4000 } })
            return Dataset(header,rows.drop(1))
        }

        fun xlsx(file: File): Dataset {
            val sheet = OoxmlReader.read(file).blocks.filterIsInstance<OfficeBlock.Sheet>().first()
            require(!sheet.truncated && sheet.cells.isNotEmpty() && sheet.cells.none { it.formula!=null })
            val height = sheet.cells.maxOf { OoxmlReader.row(it.ref) }
            val width = sheet.cells.maxOf { OoxmlReader.column(it.ref) }
            require(height in 2..5001 && width in 1..60)
            val grid = List(height) { MutableList(width) { "" } }
            for (cell in sheet.cells) grid[OoxmlReader.row(cell.ref)-1][OoxmlReader.column(cell.ref)-1] = cell.value.orEmpty().trim()
            return validate(grid)
        }

        fun csv(input: String): Dataset {
            val text = input.removePrefix("\uFEFF").replace("\r\n","\n").replace('\r','\n')
            val separator = if (';' in text.substringBefore('\n') && ',' !in text.substringBefore('\n')) ';' else ','
            val rows = mutableListOf<List<String>>()
            var row = mutableListOf<String>()
            val field = StringBuilder()
            var quoted = false
            var closed = false
            var i = 0
            while (i <= text.length) {
                val c = text.getOrNull(i++) ?: '\n'
                when {
                    c == '"' && quoted && text.getOrNull(i)=='"' -> { field.append('"'); i++ }
                    c == '"' && quoted -> { quoted = false; closed = true }
                    quoted -> field.append(c)
                    c == '"' -> { require(field.isEmpty() && !closed); quoted = true }
                    c == separator || c == '\n' -> {
                        require(row.size < 60)
                        row.add(field.toString().trim())
                        field.clear()
                        closed = false
                        if (c=='\n') {
                            if (row.size>1 || row[0].isNotEmpty()) rows.add(row)
                            row = mutableListOf()
                            require(rows.size<=5001)
                        }
                    }
                    else -> { require(!closed); field.append(c) }
                }
                require(field.length <= 4000)
            }
            require(!quoted)
            return validate(rows)
        }
    }
}

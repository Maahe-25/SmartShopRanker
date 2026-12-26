package com.smartshop.ranker.domain

data class DeviceSpecItem(
    val id: Long = 0L,
    val name: String,
    val specs: String = "",
    val maxPrice: Double? = null,
    val minSales: Int? = null,
    val completed: Boolean = false
) {
    fun searchQuery(): String {
        val cleanName = name.trim()
        val cleanSpecs = specs.trim()
        return if (cleanSpecs.isNotEmpty() && !cleanName.contains(cleanSpecs, ignoreCase = true)) {
            "$cleanName $cleanSpecs".take(120)
        } else {
            cleanName.take(120)
        }
    }

    fun specTokens(): List<String> {
        return specs.split(Regex("[\\s,;/+|]+"))
            .map { it.trim().lowercase() }
            .filter { it.length >= 2 }
            .distinct()
    }
}

object DeviceListParser {
    fun parseTextOrCsv(rawContent: String): List<DeviceSpecItem> {
        val lines = rawContent.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }

        val result = mutableListOf<DeviceSpecItem>()
        for ((idx, line) in lines.withIndex()) {
            if (idx == 0 && (line.contains("device", ignoreCase = true) || line.contains("name", ignoreCase = true)) &&
                (line.contains("spec", ignoreCase = true) || line.contains("price", ignoreCase = true))
            ) {
                continue
            }

            val parts = if (line.contains(",")) {
                line.split(",").map { it.trim().trim('"') }
            } else if (line.contains("\t")) {
                line.split("\t").map { it.trim() }
            } else {
                listOf(line)
            }

            val name = parts.getOrNull(0).orEmpty().trim()
            if (name.isEmpty()) continue
            val specs = parts.getOrNull(1).orEmpty().trim()
            val maxPrice = parts.getOrNull(2)?.replace(Regex("[^0-9.]"), "")?.toDoubleOrNull()
            val minSales = parts.getOrNull(3)?.replace(Regex("[^0-9]"), "")?.toIntOrNull()

            result += DeviceSpecItem(
                name = name,
                specs = specs,
                maxPrice = maxPrice,
                minSales = minSales
            )
        }
        return result
    }
}

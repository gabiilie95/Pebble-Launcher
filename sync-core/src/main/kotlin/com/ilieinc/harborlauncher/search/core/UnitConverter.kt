package com.ilieinc.harborlauncher.search.core

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.util.Locale

/**
 * Turns queries such as "5 km to mi", "100 f in c", "3 cups" or "70°F" into a conversion, the way Pixel search
 * answers unit questions. Pure Kotlin so it can be unit tested without Android.
 */
object UnitConverter {

    data class Conversion(val input: String, val output: String)

    private enum class Dimension { LENGTH, MASS, TEMPERATURE, VOLUME, SPEED, AREA, DATA }

    /** A unit with its factor to the dimension's base unit (temperature is handled separately). */
    private data class Unit(val symbol: String, val dimension: Dimension, val factor: Double, val aliases: List<String>)

    private val units = listOf(
        Unit("mm", Dimension.LENGTH, 0.001, listOf("mm", "millimeter", "millimeters", "millimetre", "millimetres")),
        Unit("cm", Dimension.LENGTH, 0.01, listOf("cm", "centimeter", "centimeters", "centimetre", "centimetres")),
        Unit("m", Dimension.LENGTH, 1.0, listOf("m", "meter", "meters", "metre", "metres")),
        Unit("km", Dimension.LENGTH, 1000.0, listOf("km", "kilometer", "kilometers", "kilometre", "kilometres", "kms")),
        Unit("in", Dimension.LENGTH, 0.0254, listOf("in", "inch", "inches", "\"")),
        Unit("ft", Dimension.LENGTH, 0.3048, listOf("ft", "foot", "feet", "'")),
        Unit("yd", Dimension.LENGTH, 0.9144, listOf("yd", "yard", "yards")),
        Unit("mi", Dimension.LENGTH, 1609.344, listOf("mi", "mile", "miles")),

        Unit("mg", Dimension.MASS, 0.001, listOf("mg", "milligram", "milligrams")),
        Unit("g", Dimension.MASS, 1.0, listOf("g", "gram", "grams", "gr")),
        Unit("kg", Dimension.MASS, 1000.0, listOf("kg", "kilogram", "kilograms", "kilo", "kilos", "kgs")),
        Unit("oz", Dimension.MASS, 28.349523125, listOf("oz", "ounce", "ounces")),
        Unit("lb", Dimension.MASS, 453.59237, listOf("lb", "lbs", "pound", "pounds")),
        Unit("st", Dimension.MASS, 6350.29318, listOf("st", "stone", "stones")),

        Unit("ml", Dimension.VOLUME, 0.001, listOf("ml", "milliliter", "milliliters", "millilitre", "millilitres")),
        Unit("l", Dimension.VOLUME, 1.0, listOf("l", "liter", "liters", "litre", "litres")),
        Unit("fl oz", Dimension.VOLUME, 0.0295735295625, listOf("fl oz", "floz", "fluid ounce", "fluid ounces")),
        Unit("cup", Dimension.VOLUME, 0.2365882365, listOf("cup", "cups")),
        Unit("pt", Dimension.VOLUME, 0.473176473, listOf("pt", "pint", "pints")),
        Unit("qt", Dimension.VOLUME, 0.946352946, listOf("qt", "quart", "quarts")),
        Unit("gal", Dimension.VOLUME, 3.785411784, listOf("gal", "gallon", "gallons")),
        Unit("tbsp", Dimension.VOLUME, 0.01478676478125, listOf("tbsp", "tablespoon", "tablespoons")),
        Unit("tsp", Dimension.VOLUME, 0.00492892159375, listOf("tsp", "teaspoon", "teaspoons")),

        Unit("km/h", Dimension.SPEED, 1 / 3.6, listOf("km/h", "kmh", "kph", "kmph")),
        Unit("mph", Dimension.SPEED, 0.44704, listOf("mph", "mi/h")),
        Unit("m/s", Dimension.SPEED, 1.0, listOf("m/s", "mps")),
        Unit("kn", Dimension.SPEED, 0.514444, listOf("kn", "knot", "knots")),

        Unit("m²", Dimension.AREA, 1.0, listOf("m2", "m²", "sqm", "sq m", "square meter", "square meters")),
        Unit("ft²", Dimension.AREA, 0.09290304, listOf("ft2", "ft²", "sqft", "sq ft", "square foot", "square feet")),
        Unit("acre", Dimension.AREA, 4046.8564224, listOf("acre", "acres", "ac")),
        Unit("ha", Dimension.AREA, 10000.0, listOf("ha", "hectare", "hectares")),

        Unit("KB", Dimension.DATA, 1e3, listOf("kb", "kilobyte", "kilobytes")),
        Unit("MB", Dimension.DATA, 1e6, listOf("mb", "megabyte", "megabytes")),
        Unit("GB", Dimension.DATA, 1e9, listOf("gb", "gigabyte", "gigabytes")),
        Unit("TB", Dimension.DATA, 1e12, listOf("tb", "terabyte", "terabytes")),
    )

    private val temperatures = mapOf(
        "°C" to listOf("c", "°c", "celsius", "centigrade", "degrees c", "degree c", "degrees celsius"),
        "°F" to listOf("f", "°f", "fahrenheit", "degrees f", "degree f", "degrees fahrenheit"),
        "K" to listOf("k", "kelvin"),
    )

    /** When the query names no target unit, convert to the usual counterpart. */
    private val defaultTargets = mapOf(
        "mm" to "in", "cm" to "in", "m" to "ft", "km" to "mi", "in" to "cm", "ft" to "m", "yd" to "m", "mi" to "km",
        "mg" to "g", "g" to "oz", "kg" to "lb", "oz" to "g", "lb" to "kg", "st" to "kg",
        "ml" to "fl oz", "l" to "gal", "fl oz" to "ml", "cup" to "ml", "pt" to "ml", "qt" to "l", "gal" to "l",
        "tbsp" to "ml", "tsp" to "ml",
        "km/h" to "mph", "mph" to "km/h", "m/s" to "km/h", "kn" to "km/h",
        "m²" to "ft²", "ft²" to "m²", "acre" to "ha", "ha" to "acre",
        "°C" to "°F", "°F" to "°C", "K" to "°C",
    )

    private val queryPattern = Regex(
        """^\s*(-?\d+(?:[.,]\d+)?)\s*(.+?)(?:\s+(?:to|in|into|as|=)\s+(.+?))?\s*$""",
        RegexOption.IGNORE_CASE,
    )

    fun convert(query: String, locale: Locale = Locale.getDefault()): Conversion? {
        val match = queryPattern.matchEntire(query.trim()) ?: return null
        val amount = match.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        val fromText = normalize(match.groupValues[2])
        val toText = match.groupValues[3].takeIf { it.isNotBlank() }?.let(::normalize)

        val fromTemp = temperatureSymbol(fromText)
        // Bare "c", "f" or "k" is too ambiguous on its own ("5 k" is more likely five thousand).
        if (fromTemp != null && (toText != null || fromText.length > 1)) {
            val toTemp = toText?.let(::temperatureSymbol) ?: defaultTargets[fromTemp] ?: return null
            if (toText != null && temperatureSymbol(toText) == null) return null
            if (toTemp == fromTemp) return null
            val result = fromKelvin(toKelvin(amount, fromTemp), toTemp)
            return Conversion("${format(amount, locale)} $fromTemp", "${format(result, locale)} $toTemp")
        }

        val from = findUnit(fromText) ?: return null
        val to = if (toText != null) {
            findUnit(toText) ?: return null
        } else {
            units.first { it.symbol == (defaultTargets[from.symbol] ?: return null) }
        }
        if (from.dimension != to.dimension || from == to) return null
        val result = amount * from.factor / to.factor
        return Conversion("${format(amount, locale)} ${from.symbol}", "${format(result, locale)} ${to.symbol}")
    }

    private fun normalize(text: String) = text.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")

    private fun findUnit(text: String): Unit? {
        // "KB" etc. are matched case-insensitively; "m" vs "M" ambiguity does not arise for the units above.
        return units.firstOrNull { unit -> text in unit.aliases }
    }

    private fun temperatureSymbol(text: String): String? =
        temperatures.entries.firstOrNull { (_, aliases) -> text in aliases }?.key

    private fun toKelvin(value: Double, symbol: String) = when (symbol) {
        "°C" -> value + 273.15
        "°F" -> (value - 32) * 5 / 9 + 273.15
        else -> value
    }

    private fun fromKelvin(value: Double, symbol: String) = when (symbol) {
        "°C" -> value - 273.15
        "°F" -> (value - 273.15) * 9 / 5 + 32
        else -> value
    }

    /** Up to 4 decimals (more for tiny values), trailing zeros removed. */
    internal fun format(value: Double, locale: Locale = Locale.ROOT): String {
        if (value.isNaN() || value.isInfinite()) return value.toString()
        var decimal = BigDecimal(value).round(MathContext(12))
        decimal = if (decimal.abs() >= BigDecimal.ONE || decimal.signum() == 0) {
            decimal.setScale(4, RoundingMode.HALF_UP)
        } else {
            decimal.round(MathContext(4))
        }
        val plain = decimal.stripTrailingZeros().toPlainString()
        val separator = java.text.DecimalFormatSymbols.getInstance(locale).decimalSeparator
        return if (separator == '.') plain else plain.replace('.', separator)
    }
}

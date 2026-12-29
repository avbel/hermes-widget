package com.hermes.widget

import com.hermes.widget.core.validation.PayloadValidator
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PayloadFixturesTest {
    private fun findSchemaFixturesDir(): File {
        val candidates = listOf(
            File("../../schema/fixtures"),
            File("../schema/fixtures"),
            File("schema/fixtures"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate schema/fixtures from ${File(".").absolutePath}")
    }

    @Test
    fun allValidFixturesDecodeAndValidate() {
        val validDir = File(findSchemaFixturesDir(), "valid")
        val files = validDir.listFiles { f -> f.extension == "json" }?.sorted() ?: emptyList()
        assertTrue("Expected valid fixtures", files.isNotEmpty())
        for (file in files) {
            val payload = PayloadValidator.decodeAndValidate(file.readText())
            val errors = PayloadValidator.validate(payload)
            assertTrue("Expected ${file.name} to be valid, got: $errors", errors.isEmpty())
        }
    }

    @Test
    fun allInvalidFixturesFailDecodeOrValidation() {
        val invalidDir = File(findSchemaFixturesDir(), "invalid")
        val files = invalidDir.listFiles { f -> f.extension == "json" }?.sorted() ?: emptyList()
        assertTrue("Expected invalid fixtures", files.isNotEmpty())
        for (file in files) {
            val failed = runCatching {
                PayloadValidator.decodeAndValidate(file.readText())
            }.isFailure
            assertTrue("Expected ${file.name} to fail validation", failed)
        }
    }
}

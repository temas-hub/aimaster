package com.temas.aimaster.payments.upc

import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

enum class UpcEnvironment(val endpoint: String) {
    TEST("https://ecg.test.upc.ua/mt/tran"),
    PRODUCTION("https://secure.upc.ua/mt/tran")
}

data class UpcProviderConfig(
    val merchantId: String,
    val terminalId: String,
    val endpoint: String = UpcEnvironment.TEST.endpoint,
    val connectTimeoutMs: Int = 15_000,
    val readTimeoutMs: Int = 30_000
) {
    init {
        require(merchantId.isNotBlank()) { "merchantId must not be blank" }
        require(terminalId.isNotBlank()) { "terminalId must not be blank" }
        require(endpoint.isNotBlank()) { "endpoint must not be blank" }
        require(connectTimeoutMs > 0) { "connectTimeoutMs must be positive" }
        require(readTimeoutMs > 0) { "readTimeoutMs must be positive" }
    }

    companion object {
        private const val MERCHANT_ID_KEY = "UPC_MERCHANT_ID"
        private const val TERMINAL_ID_KEY = "UPC_TERMINAL_ID"
        private const val ENDPOINT_KEY = "UPC_ENDPOINT"
        private const val ENV_KEY = "UPC_ENV"
        private const val CONNECT_TIMEOUT_KEY = "UPC_CONNECT_TIMEOUT_MS"
        private const val READ_TIMEOUT_KEY = "UPC_READ_TIMEOUT_MS"

        fun fromEnvironment(environment: Map<String, String> = System.getenv()): UpcProviderConfig {
            val merchantId = requireEnv(environment, MERCHANT_ID_KEY)
            val terminalId = requireEnv(environment, TERMINAL_ID_KEY)

            val endpoint = when {
                !environment[ENDPOINT_KEY].isNullOrBlank() -> environment[ENDPOINT_KEY]!!.trim()
                else -> parseEnvironment(environment[ENV_KEY]).endpoint
            }

            val connectTimeoutMs = parseTimeout(environment[CONNECT_TIMEOUT_KEY], 15_000)
            val readTimeoutMs = parseTimeout(environment[READ_TIMEOUT_KEY], 30_000)

            return UpcProviderConfig(
                merchantId = merchantId,
                terminalId = terminalId,
                endpoint = endpoint,
                connectTimeoutMs = connectTimeoutMs,
                readTimeoutMs = readTimeoutMs
            )
        }

        private fun requireEnv(environment: Map<String, String>, key: String): String {
            val value = environment[key]?.trim()
            require(!value.isNullOrBlank()) { "$key is required" }
            return value
        }

        private fun parseEnvironment(rawValue: String?): UpcEnvironment {
            return when (rawValue?.trim()?.toUpperCase(Locale.US)) {
                "PROD", "PRODUCTION", "LIVE" -> UpcEnvironment.PRODUCTION
                else -> UpcEnvironment.TEST
            }
        }

        private fun parseTimeout(rawValue: String?, defaultValue: Int): Int {
            if (rawValue.isNullOrBlank()) {
                return defaultValue
            }
            return rawValue.trim().toIntOrNull() ?: defaultValue
        }
    }
}

data class UpcWithdrawalRequest(
    val trackingId: String,
    val amountMinor: Long,
    val recipientCardNumber: String,
    val senderAccountNumber: String,
    val senderName: String,
    val senderIban: String? = null,
    val recipientIban: String? = null,
    val recipientName: String? = null,
    val currencyCode: String = "980",
    val surchargeMinor: Long = 0L
) {
    init {
        require(trackingId.isNotBlank()) { "trackingId must not be blank" }
        require(trackingId.length <= 20) { "trackingId must be at most 20 characters" }
        require(amountMinor > 0) { "amountMinor must be positive" }
        require(currencyCode.matches(Regex("^\\d{3}$"))) { "currencyCode must contain 3 digits" }
        require(surchargeMinor >= 0) { "surchargeMinor must not be negative" }
        require(recipientCardNumber.matches(Regex("^\\d{10,19}$"))) {
            "recipientCardNumber must contain 10..19 digits"
        }
        require(senderAccountNumber.isNotBlank()) { "senderAccountNumber must not be blank" }
        require(senderName.isNotBlank()) { "senderName must not be blank" }

        val normalizedIban = normalizeIban(senderIban)
        if (normalizedIban != null) {
            require(normalizedIban.matches(Regex("^[A-Z0-9]{15,34}$"))) {
                "senderIban must be a valid IBAN format"
            }
        }

        val normalizedRecipientIban = normalizeIban(recipientIban)
        if (normalizedRecipientIban != null) {
            require(normalizedRecipientIban.matches(Regex("^[A-Z0-9]{15,34}$"))) {
                "recipientIban must be a valid IBAN format"
            }
        }
    }
}

data class UpcWithdrawalResponse(
    val trackingId: String?,
    val statusCode: String?,
    val statusMessage: String?,
    val approvalCode: String?,
    val authCode: String?,
    val rrn: String?,
    val transactionDate: String?,
    val httpStatus: Int,
    val rawResponse: String
) {
    val approved: Boolean
        get() = statusCode == APPROVED_CODE

    companion object {
        const val APPROVED_CODE = "000"
    }
}

class UpcProviderException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

class UpcAccountToCardProvider(
    private val config: UpcProviderConfig
) {
    fun withdrawToCard(request: UpcWithdrawalRequest): UpcWithdrawalResponse {
        val payload = UpcXmlCodec.buildTransactionRequest(config, request)
        return execute(payload)
    }

    private fun execute(payload: String): UpcWithdrawalResponse {
        val connection = URL(config.endpoint).openConnection() as HttpURLConnection
        return try {
            connection.requestMethod = "POST"
            connection.connectTimeout = config.connectTimeoutMs
            connection.readTimeout = config.readTimeoutMs
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/xml; charset=UTF-8")
            connection.setRequestProperty("Accept", "application/xml")

            connection.outputStream.use { output ->
                output.write(payload.toByteArray(StandardCharsets.UTF_8))
            }

            val status = connection.responseCode
            val responseBody = readResponseBody(connection, status)
            if (responseBody.isBlank()) {
                throw UpcProviderException("UPC returned empty response, httpStatus=$status")
            }
            val parsed = UpcXmlCodec.parseTransactionResponse(responseBody)
            parsed.copy(httpStatus = status, rawResponse = responseBody)
        } catch (providerException: UpcProviderException) {
            throw providerException
        } catch (exception: Exception) {
            throw UpcProviderException("Failed to execute UPC withdrawal request", exception)
        } finally {
            connection.disconnect()
        }
    }

    private fun readResponseBody(connection: HttpURLConnection, statusCode: Int): String {
        val stream = if (statusCode in 200..299) {
            connection.inputStream
        } else {
            connection.errorStream ?: connection.inputStream
        }
        if (stream == null) {
            return ""
        }
        return stream.bufferedReader(StandardCharsets.UTF_8).use { reader ->
            reader.readText()
        }
    }
}

internal object UpcXmlCodec {
    fun buildTransactionRequest(config: UpcProviderConfig, request: UpcWithdrawalRequest): String {
        val senderIban = normalizeIban(request.senderIban)
        val recipientIban = normalizeIban(request.recipientIban)
        val recipientName = request.recipientName?.trim()

        val builder = StringBuilder(512)
        builder.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        builder.append("<TransactionRequest>\n")
        appendTag(builder, 1, "MerchantId", config.merchantId)
        appendTag(builder, 1, "TerminalId", config.terminalId)
        appendTag(builder, 1, "TrackingId", request.trackingId)
        builder.append("  <Amount>\n")
        appendTag(builder, 2, "Value", request.amountMinor.toString())
        appendTag(builder, 2, "CurrencyCode", request.currencyCode)
        appendTag(builder, 2, "Surcharge", request.surchargeMinor.toString())
        builder.append("  </Amount>\n")

        builder.append("  <Funding>\n")
        builder.append("    <SenderInfo>\n")
        appendTag(builder, 3, "Name", request.senderName)
        builder.append("    </SenderInfo>\n")
        if (senderIban != null) {
            builder.append("    <AdditionalData>\n")
            appendTag(builder, 3, "AccountNumber", senderIban)
            builder.append("    </AdditionalData>\n")
        }
        builder.append("  </Funding>\n")

        builder.append("  <Payment>\n")
        appendTag(builder, 2, "RecipientCardNumber", request.recipientCardNumber)
        appendTag(builder, 2, "SenderAccountNumber", request.senderAccountNumber)
        if (!recipientName.isNullOrBlank()) {
            builder.append("    <PaymentInfo>\n")
            appendTag(builder, 3, "Name", recipientName)
            builder.append("    </PaymentInfo>\n")
        }
        if (recipientIban != null) {
            builder.append("    <AdditionalData>\n")
            appendTag(builder, 3, "AccountNumber", recipientIban)
            builder.append("    </AdditionalData>\n")
        }
        builder.append("  </Payment>\n")
        builder.append("</TransactionRequest>")

        return builder.toString()
    }

    fun parseTransactionResponse(xml: String): UpcWithdrawalResponse {
        val documentBuilderFactory = createSecureDocumentBuilderFactory()
        val documentBuilder = documentBuilderFactory.newDocumentBuilder()
        val document = documentBuilder.parse(InputSource(StringReader(xml)))
        val root = document.documentElement
            ?: throw UpcProviderException("Unable to parse UPC response root element")
        val rootName = root.localName ?: root.nodeName
        if (!"TransactionResponse".equals(rootName, ignoreCase = true)) {
            throw UpcProviderException("Unexpected UPC response root element: $rootName")
        }

        val statusElement = root.firstElement("Status")
        val paymentResultElement = root.firstElement("PaymentResult")

        return UpcWithdrawalResponse(
            trackingId = root.text("TrackingId"),
            statusCode = statusElement?.text("Code"),
            statusMessage = statusElement?.text("Message"),
            approvalCode = paymentResultElement?.text("ApprovalCode"),
            authCode = paymentResultElement?.text("AuthCode"),
            rrn = paymentResultElement?.text("RRN"),
            transactionDate = paymentResultElement?.text("Date"),
            httpStatus = -1,
            rawResponse = xml
        )
    }

    private fun createSecureDocumentBuilderFactory(): DocumentBuilderFactory {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        factory.isXIncludeAware = false
        factory.isExpandEntityReferences = false

        setFeatureIfSupported(factory, "http://apache.org/xml/features/disallow-doctype-decl", true)
        setFeatureIfSupported(factory, "http://xml.org/sax/features/external-general-entities", false)
        setFeatureIfSupported(factory, "http://xml.org/sax/features/external-parameter-entities", false)
        setFeatureIfSupported(factory, "http://apache.org/xml/features/nonvalidating/load-external-dtd", false)

        return factory
    }

    private fun setFeatureIfSupported(factory: DocumentBuilderFactory, name: String, value: Boolean) {
        try {
            factory.setFeature(name, value)
        } catch (_: Exception) {
            // Some XML parsers do not support every feature; keep best-effort hardening.
        }
    }

    private fun appendTag(builder: StringBuilder, indentLevel: Int, tagName: String, value: String) {
        repeat(indentLevel) { builder.append("  ") }
        builder.append("<").append(tagName).append(">")
        builder.append(escapeXml(value))
        builder.append("</").append(tagName).append(">\n")
    }

    private fun escapeXml(value: String): String {
        return value
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
    }

    private fun Element.text(tagName: String): String? {
        val nodes = getElementsByTagName(tagName)
        if (nodes.length == 0) {
            return null
        }
        val value = nodes.item(0)?.textContent?.trim()
        return if (value.isNullOrEmpty()) null else value
    }

    private fun Element.firstElement(tagName: String): Element? {
        val nodes = getElementsByTagName(tagName)
        if (nodes.length == 0) {
            return null
        }
        val first = nodes.item(0)
        return if (first is Element) first else null
    }
}

private fun normalizeIban(iban: String?): String? {
    if (iban.isNullOrBlank()) {
        return null
    }
    return iban.replace(" ", "").toUpperCase(Locale.US)
}

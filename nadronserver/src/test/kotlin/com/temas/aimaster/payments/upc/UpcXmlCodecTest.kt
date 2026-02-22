package com.temas.aimaster.payments.upc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpcXmlCodecTest {

    private val config = UpcProviderConfig(
        merchantId = "1753945",
        terminalId = "E7881945",
        endpoint = UpcEnvironment.TEST.endpoint
    )

    @Test
    fun `build request includes mandatory fields and sender iban`() {
        val request = UpcWithdrawalRequest(
            trackingId = "A2C1698931427558",
            amountMinor = 10000,
            recipientCardNumber = "5167800000008133",
            senderAccountNumber = "26385001215533",
            senderName = "NATALIIA POPOVA",
            senderIban = "UA593805260000026203205509917",
            recipientIban = "UA463805260000002650600335868",
            recipientName = "ROMAN LYSAK"
        )

        val xml = UpcXmlCodec.buildTransactionRequest(config, request)

        assertTrue(xml.contains("<MerchantId>1753945</MerchantId>"))
        assertTrue(xml.contains("<TerminalId>E7881945</TerminalId>"))
        assertTrue(xml.contains("<TrackingId>A2C1698931427558</TrackingId>"))
        assertTrue(xml.contains("<Value>10000</Value>"))
        assertTrue(xml.contains("<CurrencyCode>980</CurrencyCode>"))
        assertTrue(xml.contains("<Surcharge>0</Surcharge>"))
        assertTrue(xml.contains("<RecipientCardNumber>5167800000008133</RecipientCardNumber>"))
        assertTrue(xml.contains("<SenderAccountNumber>26385001215533</SenderAccountNumber>"))
        assertTrue(xml.contains("<Name>NATALIIA POPOVA</Name>"))
        assertTrue(xml.contains("<AccountNumber>UA593805260000026203205509917</AccountNumber>"))
        assertTrue(xml.contains("<AccountNumber>UA463805260000002650600335868</AccountNumber>"))
    }

    @Test
    fun `build request omits additional data when iban is not provided`() {
        val request = UpcWithdrawalRequest(
            trackingId = "A2C1698931427559",
            amountMinor = 20000,
            recipientCardNumber = "5167800000008134",
            senderAccountNumber = "26385001215534",
            senderName = "NATALIIA POPOVA"
        )

        val xml = UpcXmlCodec.buildTransactionRequest(config, request)

        assertFalse(xml.contains("<AdditionalData>"))
    }

    @Test
    fun `parse response extracts approved transaction fields`() {
        val responseXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="no"?>
            <TransactionResponse>
              <TrackingId>20217468</TrackingId>
              <Status>
                <Code>000</Code>
                <Message>Approved</Message>
              </Status>
              <PaymentResult>
                <Date>2025-02-21 11:51:42 +0200</Date>
                <ApprovalCode>094992</ApprovalCode>
                <AuthCode>000</AuthCode>
                <RRN>505211004625</RRN>
              </PaymentResult>
              <Signature></Signature>
            </TransactionResponse>
        """.trimIndent()

        val response = UpcXmlCodec.parseTransactionResponse(responseXml)

        assertEquals("20217468", response.trackingId)
        assertEquals("000", response.statusCode)
        assertEquals("Approved", response.statusMessage)
        assertEquals("094992", response.approvalCode)
        assertEquals("000", response.authCode)
        assertEquals("505211004625", response.rrn)
        assertEquals("2025-02-21 11:51:42 +0200", response.transactionDate)
        assertTrue(response.approved)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `request validation rejects invalid iban`() {
        UpcWithdrawalRequest(
            trackingId = "A2C1698931427560",
            amountMinor = 10000,
            recipientCardNumber = "5167800000008135",
            senderAccountNumber = "26385001215535",
            senderName = "NATALIIA POPOVA",
            senderIban = "INVALID_IBAN"
        )
    }
}

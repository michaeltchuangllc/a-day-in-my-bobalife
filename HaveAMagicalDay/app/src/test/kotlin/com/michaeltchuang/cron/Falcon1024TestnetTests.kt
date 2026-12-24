package com.michaeltchuang.cron

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import uniffi.algokit_composer_ffi.CommonTxnParams
import uniffi.algokit_composer_ffi.ComposerParams
import uniffi.algokit_composer_ffi.PaymentParams
import uniffi.algokit_composer_ffi.SuggestedParams
import uniffi.algokit_composer_ffi.TxnParams
import uniffi.algokit_composer_ffi.TxnParamsKind
import uniffi.algokit_composer_ffi.compose
import uniffi.algokit_crypto_ffi.falcon1024AccountFromEntropy
import uniffi.algokit_crypto_ffi.falcon1024RawSign
import uniffi.algokit_transact_ffi.decodeTransaction
import uniffi.algokit_transact_ffi.encodeSignedTransaction
import uniffi.algokit_transact_ffi.encodeTransaction
import uniffi.algokit_transact_ffi.getTransactionId
import uniffi.algokit_transact_ffi.pqSchemeFalcon1024
import uniffi.algokit_transact_ffi.pqSignTransaction
import java.net.HttpURLConnection
import java.net.URI
import java.time.Instant
import java.util.Base64

/**
 * Broadcasts a real transaction to testnet, so it only runs when asked to:
 *
 *     TESTNET_TESTS=true ./gradlew test --tests '*Falcon1024TestnetTests*'
 *
 * The sender uses a publicly known key, so anyone can spend its balance. Top it up from the testnet
 * dispenser when it runs low, and never send it mainnet funds.
 */
class Falcon1024TestnetTests {
    private val sender = falcon1024AccountFromEntropy(ByteArray(32) { (it + 1).toByte() })

    @Test
    fun zeroAlgoFalconPaymentIsConfirmedOnTestnet() {
        assumeTrue("Set TESTNET_TESTS=true to run", System.getenv("TESTNET_TESTS") == "true")

        val params = request("GET", "/v2/transactions/params")
        assertEquals("Must only ever run against testnet", TESTNET_GENESIS_ID, params.getString("genesis-id"))

        val lastRound = params.getLong("last-round")
        val unsignedBytes =
            compose(
                txnParams =
                    listOf(
                        TxnParams(
                            kind = TxnParamsKind.PAYMENT,
                            payment =
                                PaymentParams(
                                    common =
                                        CommonTxnParams(
                                            sender = sender.addressString,
                                            // A unique note keeps repeated runs from colliding on transaction ID.
                                            note = "Falcon-1024 test ${Instant.now()}".toByteArray(Charsets.UTF_8),
                                        ),
                                    receiver = sender.addressString,
                                    amount = 0uL,
                                ),
                        ),
                    ),
                composerParams =
                    ComposerParams(
                        suggestedParams =
                            SuggestedParams(
                                fee = FEE_MICRO_ALGOS,
                                flatFee = true,
                                firstRoundValid = lastRound.toULong(),
                                lastRoundValid = (lastRound + 1000).toULong(),
                                genesisHash = Base64.getDecoder().decode(params.getString("genesis-hash")),
                                genesisId = TESTNET_GENESIS_ID,
                            ),
                    ),
            ).single()
        val transaction = decodeTransaction(unsignedBytes)
        val signature = falcon1024RawSign(sender.privateKey, encodeTransaction(transaction))
        val signed = pqSignTransaction(sender.publicKey, signature, pqSchemeFalcon1024(), transaction)

        val txnId = request("POST", "/v2/transactions", encodeSignedTransaction(signed)).getString("txId")
        assertEquals("Node and library must agree on the ID", getTransactionId(transaction), txnId)
        println("Submitted Falcon-1024 transaction: $LORA_TRANSACTION_URL/$txnId")

        val confirmed = awaitConfirmation(txnId)
        println("Confirmed in round ${confirmed.getLong("confirmed-round")}")
        val confirmedTxn = confirmed.getJSONObject("txn")
        assertTrue("Confirmed with a Falcon signature", confirmedTxn.has("pqsig"))
        assertFalse("No Ed25519 signature", confirmedTxn.has("sig"))
    }

    private fun awaitConfirmation(txnId: String): JSONObject {
        repeat(MAX_POLLS) {
            val pending = request("GET", "/v2/transactions/pending/$txnId?format=json")
            assertEquals("Rejected by the pool", "", pending.optString("pool-error"))
            if (pending.optLong("confirmed-round") > 0) return pending
            Thread.sleep(POLL_DELAY_MS)
        }
        throw AssertionError("Transaction $txnId was not confirmed after $MAX_POLLS polls")
    }

    private fun request(
        method: String,
        path: String,
        body: ByteArray? = null,
    ): JSONObject {
        val connection = URI(TESTNET_ALGOD + path).toURL().openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.connectTimeout = HTTP_TIMEOUT_MS
        connection.readTimeout = HTTP_TIMEOUT_MS
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/x-binary")
            connection.outputStream.use { it.write(body) }
        }
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        assertTrue("$method $path failed: HTTP $code $text", code in 200..299)
        return JSONObject(text)
    }

    private companion object {
        const val TESTNET_ALGOD = "https://testnet-api.algonode.cloud"
        const val LORA_TRANSACTION_URL = "https://lora.algokit.io/testnet/transaction"
        const val TESTNET_GENESIS_ID = "testnet-v1.0"
        const val FEE_MICRO_ALGOS = 3000uL
        const val HTTP_TIMEOUT_MS = 15_000
        const val POLL_DELAY_MS = 1000L
        const val MAX_POLLS = 30
    }
}

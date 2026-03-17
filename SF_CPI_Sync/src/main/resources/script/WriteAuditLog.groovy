/**
 * WriteAuditLog.groovy
 *
 * Step 5 of the SF-CPI Sync flow.
 *
 * Responsibilities:
 *   - Records the outcome for each employee record processed
 *   - Updates running counters in exchange properties
 *   - Logs to SAP CPI Message Processing Log (MPL) via the
 *     MessageLog API so entries appear in the Monitor
 *   - Handles all three outcomes: SKIP, UPDATE, INSERT
 *   - On UPSERT error, records error detail without stopping the batch
 */

import com.sap.gateway.ip.core.customdev.util.Message
import com.sap.it.api.msglog.MessageLogFactory
import java.util.logging.Logger

def Logger log = Logger.getLogger("WriteAuditLog.groovy")

def Message processData(Message message) {

    String batchId       = message.getProperty("SF_BatchId")        as String
    String userId        = message.getProperty("SF_UserId")         as String
    String opType        = message.getProperty("SF_OperationType")  as String
    String hasDiff       = message.getProperty("SF_HasDifferences") as String
    String diffFields    = message.getProperty("SF_DiffFields")     as String
    String upsertStatus  = message.getProperty("SF_UpsertStatus")   as String ?: "SUCCESS"
    String errorMessage  = message.getProperty("SF_ErrorMessage")   as String ?: ""

    // ── Update running counters ───────────────────────────────────────────
    int processed = (message.getProperty("SF_ProcessedCount") as Integer) + 1
    message.setProperty("SF_ProcessedCount", processed.toString())

    switch (opType) {
        case "INSERT":
            int cnt = (message.getProperty("SF_InsertedCount") as Integer) + 1
            message.setProperty("SF_InsertedCount", cnt.toString())
            break
        case "UPDATE":
            int cnt = (message.getProperty("SF_UpdatedCount") as Integer) + 1
            message.setProperty("SF_UpdatedCount", cnt.toString())
            break
        case "SKIP":
            int cnt = (message.getProperty("SF_SkippedCount") as Integer) + 1
            message.setProperty("SF_SkippedCount", cnt.toString())
            break
    }

    if (upsertStatus == "ERROR") {
        int cnt = (message.getProperty("SF_ErrorCount") as Integer) + 1
        message.setProperty("SF_ErrorCount", cnt.toString())
    }

    // ── Build audit entry ─────────────────────────────────────────────────
    String timestamp = new Date().format("yyyy-MM-dd'T'HH:mm:ss'Z'", TimeZone.getTimeZone("UTC"))

    Map auditEntry = [
        batchId      : batchId,
        timestamp    : timestamp,
        userId       : userId,
        operation    : opType,
        status       : upsertStatus,
        changedFields: diffFields ?: "N/A",
        error        : errorMessage
    ]

    String auditLine = "[${timestamp}] batchId=${batchId} userId=${userId} " +
        "op=${opType} status=${upsertStatus} " +
        "fields=${diffFields ?: 'N/A'} " +
        "${errorMessage ? 'error=' + errorMessage : ''}"

    log.info(auditLine)

    // ── Write to SAP CPI Message Processing Log ───────────────────────────
    try {
        def messageLogFactory = messageContext.getMessageLogFactory()
        def messageLog        = messageLogFactory.getMessageLog(message)

        if (messageLog) {
            messageLog.addAttachmentAsString(
                "AuditLog_${userId}_${opType}",
                groovy.json.JsonOutput.toJson(auditEntry),
                "application/json"
            )
        }
    } catch (Exception e) {
        // MPL not available in all runtimes – degrade gracefully
        log.warning("[$batchId] MessageLog not available: ${e.message}")
    }

    // ── Keep original body unchanged for aggregator ───────────────────────
    message.setBody(auditLine)
    message.setHeader("Content-Type", "text/plain")

    return message
}

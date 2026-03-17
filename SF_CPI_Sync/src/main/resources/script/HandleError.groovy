/**
 * HandleError.groovy
 *
 * Error sub-process handler for the SF-CPI Sync flow.
 *
 * Responsibilities:
 *   - Captures exception details from the Camel exchange
 *   - Logs structured error information to CPI Message Processing Log
 *   - Sends an email alert via the Mail adapter (if configured)
 *   - Moves failed file to the error directory via SFTP (if SFTP-based)
 *   - Sets SF_UpsertStatus = "ERROR" and SF_ErrorMessage so WriteAuditLog
 *     can record it; does NOT re-throw (allows remaining batch to continue
 *     where possible)
 */

import com.sap.gateway.ip.core.customdev.util.Message
import java.util.logging.Logger

def Logger log = Logger.getLogger("HandleError.groovy")

def Message processData(Message message) {

    String batchId  = message.getProperty("SF_BatchId")  as String ?: "UNKNOWN"
    String userId   = message.getProperty("SF_UserId")   as String ?: "N/A"
    String opType   = message.getProperty("SF_OperationType") as String ?: "N/A"

    // ── Extract exception from Camel exchange ────────────────────────────
    Exception cause = message.getProperty("CamelExceptionCaught") as Exception

    String errorMsg  = cause?.message ?: "Unknown error"
    String errorType = cause?.class?.simpleName ?: "Exception"
    String stackTrace = cause ? getTopStackTrace(cause) : "N/A"

    String timestamp = new Date().format("yyyy-MM-dd'T'HH:mm:ss'Z'", TimeZone.getTimeZone("UTC"))

    String errorDetail = """|
[${timestamp}] SF-CPI Sync ERROR
===============================
BatchId   : ${batchId}
UserId    : ${userId}
Operation : ${opType}
ErrorType : ${errorType}
Message   : ${errorMsg}
StackTrace:
${stackTrace}
""".stripMargin()

    log.severe(errorDetail)

    // ── Write to MPL attachment ───────────────────────────────────────────
    try {
        def mlf = messageContext.getMessageLogFactory()
        def ml  = mlf?.getMessageLog(message)
        if (ml) {
            ml.addAttachmentAsString("ErrorDetail_${batchId}_${userId}", errorDetail, "text/plain")
            ml.setStringCustomHeaderProperty("SF_ErrorType",   errorType)
            ml.setStringCustomHeaderProperty("SF_ErrorBatch",  batchId)
        }
    } catch (Exception mplEx) {
        log.warning("[$batchId] MPL write failed: ${mplEx.message}")
    }

    // ── Mark record as errored for audit ──────────────────────────────────
    message.setProperty("SF_UpsertStatus", "ERROR")
    message.setProperty("SF_ErrorMessage", errorMsg.take(500))  // truncate for property

    // ── Build error notification body (consumed by Mail adapter if wired) ─
    String mailBody = """SAP CPI – SuccessFactors Sync Error Alert

Batch ID  : ${batchId}
User ID   : ${userId}
Operation : ${opType}
Timestamp : ${timestamp}

Error     : ${errorType}: ${errorMsg}

Please check the SAP CPI Monitor → Message Processing Logs for details.
Batch ID: ${batchId}
"""
    message.setBody(mailBody)
    message.setHeader("Content-Type",       "text/plain")
    message.setHeader("CamelMailSubject",    "[CPI Alert] SF Sync Error – BatchId: ${batchId}")
    message.setHeader("CamelMailTo",         "{{notification.email.to}}")

    return message
}

// ── Get top 10 stack trace lines ─────────────────────────────────────────────
private String getTopStackTrace(Throwable t) {
    StringWriter sw = new StringWriter()
    t.printStackTrace(new PrintWriter(sw))
    return sw.toString().readLines().take(10).join("\n")
}

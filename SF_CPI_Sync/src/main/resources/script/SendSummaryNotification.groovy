/**
 * SendSummaryNotification.groovy
 *
 * Final step of the SF-CPI Sync flow (after Aggregator).
 *
 * Responsibilities:
 *   - Compiles a human-readable batch summary from running counters
 *   - Writes summary as MPL attachment
 *   - Builds an email body (consumed by downstream Mail adapter if wired)
 *   - Sets final overall status: SUCCESS | PARTIAL | FAILED
 */

import com.sap.gateway.ip.core.customdev.util.Message
import java.util.logging.Logger

def Logger log = Logger.getLogger("SendSummaryNotification.groovy")

def Message processData(Message message) {

    String batchId   = message.getProperty("SF_BatchId")        as String ?: "N/A"
    int total        = (message.getProperty("SF_RecordCount")    as String)?.toInteger()  ?: 0
    int processed    = (message.getProperty("SF_ProcessedCount") as String)?.toInteger()  ?: 0
    int inserted     = (message.getProperty("SF_InsertedCount")  as String)?.toInteger()  ?: 0
    int updated      = (message.getProperty("SF_UpdatedCount")   as String)?.toInteger()  ?: 0
    int skipped      = (message.getProperty("SF_SkippedCount")   as String)?.toInteger()  ?: 0
    int errors       = (message.getProperty("SF_ErrorCount")     as String)?.toInteger()  ?: 0

    String timestamp  = new Date().format("yyyy-MM-dd'T'HH:mm:ss'Z'", TimeZone.getTimeZone("UTC"))
    String overallStatus = errors == 0
        ? "SUCCESS"
        : (errors < total ? "PARTIAL" : "FAILED")

    String summary = """
============================================================
  SAP CPI – SuccessFactors Sync Batch Summary
============================================================
  Batch ID  : ${batchId}
  Completed : ${timestamp}
  Status    : ${overallStatus}
------------------------------------------------------------
  Total Records : ${total}
  Processed     : ${processed}
  Inserted      : ${inserted}
  Updated       : ${updated}
  Skipped (no diff): ${skipped}
  Errors        : ${errors}
============================================================
""".stripIndent()

    log.info(summary)

    // ── Write to MPL ──────────────────────────────────────────────────────
    try {
        def ml = messageContext.getMessageLogFactory()?.getMessageLog(message)
        if (ml) {
            ml.addAttachmentAsString("BatchSummary_${batchId}", summary, "text/plain")
            ml.setStringCustomHeaderProperty("SF_BatchStatus",    overallStatus)
            ml.setStringCustomHeaderProperty("SF_TotalRecords",   total.toString())
            ml.setStringCustomHeaderProperty("SF_UpdatedCount",   updated.toString())
            ml.setStringCustomHeaderProperty("SF_InsertedCount",  inserted.toString())
            ml.setStringCustomHeaderProperty("SF_ErrorCount",     errors.toString())
        }
    } catch (Exception e) {
        log.warning("MPL write failed in summary: ${e.message}")
    }

    // ── Email body ────────────────────────────────────────────────────────
    message.setBody(summary)
    message.setHeader("Content-Type",    "text/plain")
    message.setHeader("CamelMailSubject",
        "[CPI] SF Sync ${overallStatus} – BatchId: ${batchId} | " +
        "Ins:${inserted} Upd:${updated} Skip:${skipped} Err:${errors}")
    message.setHeader("CamelMailTo",     "{{notification.email.to}}")

    message.setProperty("SF_BatchStatus", overallStatus)

    return message
}

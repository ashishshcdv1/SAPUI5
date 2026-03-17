/**
 * BuildUpsertPayload.groovy
 *
 * Step 4 of the SF-CPI Sync flow (only executed when SF_HasDifferences = true).
 *
 * Responsibilities:
 *   - Reads the canonical file Employee XML from property SF_FileRecord
 *   - Reads SF_OperationType (INSERT | UPDATE)
 *   - Reads SF_DiffFields to know which fields changed (UPDATE only)
 *   - Builds the OData JSON payload accepted by the SuccessFactors adapter
 *   - Sets appropriate HTTP method header:
 *       INSERT → POST
 *       UPDATE → PATCH  (only sends changed fields + key fields)
 *   - Stores the ready payload in the message body
 *
 * SuccessFactors OData v2 upsert uses HTTP UPSERT (POST with
 * x-http-method: MERGE header) but the SF CPI adapter abstracts
 * this as operationType=UPSERT.  We still set CamelHttpMethod
 * for use by any HTTP channel fallback.
 */

import com.sap.gateway.ip.core.customdev.util.Message
import groovy.json.JsonBuilder
import groovy.xml.XmlSlurper
import java.util.logging.Logger

def Logger log = Logger.getLogger("BuildUpsertPayload.groovy")

// ── Key field always included in the payload ───────────────────────────────────
final String KEY_FIELD = "userId"

// ── Mapping: file XML element → SF OData entity field name ────────────────────
final Map<String, String> FILE_TO_SF = [
    userId           : "userId",
    firstName        : "firstName",
    lastName         : "lastName",
    email            : "email",
    department       : "department",
    jobTitle         : "jobTitle",
    hireDate         : "hireDate",
    location         : "location",
    managerId        : "managerId",     // will be wrapped as { userId: ... }
    costCenter       : "costCenter",
    employmentStatus : "status"
]

// ── Fields that require special SF OData representation ────────────────────────
final Set<String> NESTED_FIELDS = ["managerId"]

def Message processData(Message message) {

    String batchId       = message.getProperty("SF_BatchId")       as String
    String operationType = message.getProperty("SF_OperationType") as String
    String diffFieldsCsv = message.getProperty("SF_DiffFields")    as String
    String fileXml       = message.getProperty("SF_FileRecord")    as String

    if (!fileXml) {
        throw new RuntimeException("[$batchId] BuildUpsertPayload: SF_FileRecord property is empty")
    }

    def emp = new XmlSlurper().parseText(fileXml)
    String userId = emp.userId?.text()?.trim()

    if (!userId) {
        throw new RuntimeException("[$batchId] BuildUpsertPayload: userId missing in file record")
    }

    // ── Determine which fields to include ─────────────────────────────────
    Set<String> fieldsToInclude

    if (operationType == "INSERT") {
        // INSERT: send all non-empty fields
        fieldsToInclude = FILE_TO_SF.keySet().findAll { fieldName ->
            emp."${fieldName}"?.text()?.trim()
        } as Set

    } else {
        // UPDATE: send only changed fields + the key
        Set<String> diffFields = diffFieldsCsv
            ? diffFieldsCsv.split(",").collect { it.trim() } as Set
            : [] as Set
        fieldsToInclude = diffFields + [KEY_FIELD]
    }

    // ── Build OData JSON body ─────────────────────────────────────────────
    Map<String, Object> payload = [:]

    fieldsToInclude.each { fileField ->
        String sfField = FILE_TO_SF.getOrDefault(fileField, fileField)
        String value   = emp."${fileField}"?.text()?.trim() ?: ""

        if (fileField == "managerId" && value) {
            // SF represents manager as a navigation property object
            payload["manager"] = [userId: value]

        } else if (fileField == "hireDate" && value) {
            // SF expects dates as /Date(epochMs)/ in OData v2
            payload[sfField] = toODataDate(value, batchId)

        } else {
            payload[sfField] = value
        }
    }

    // ── Add __metadata for OData entity type ─────────────────────────────
    String entityName  = message.getProperty("SF_EntityName") as String ?: "PerPerson"
    String sfBaseUrl   = message.getProperty("SF_BaseUrl")    as String ?: ""

    if (sfBaseUrl) {
        payload["__metadata"] = [
            type: "SFOData.${entityName}",
            uri : "${sfBaseUrl}/odata/v2/${entityName}('${userId}')"
        ]
    }

    String jsonPayload = new JsonBuilder(payload).toPrettyString()
    log.info("[$batchId] userId=$userId operationType=$operationType payload=$jsonPayload")

    // ── Set headers ───────────────────────────────────────────────────────
    message.setBody(jsonPayload)
    message.setHeader("Content-Type",  "application/json")
    message.setHeader("Accept",        "application/json")
    message.setHeader("CamelHttpMethod", operationType == "INSERT" ? "POST" : "PATCH")

    // x-http-method: MERGE used by some SF OData endpoints for upsert
    if (operationType == "UPDATE") {
        message.setHeader("x-http-method", "MERGE")
    }

    message.setProperty("SF_CurrentUserId",    userId)
    message.setProperty("SF_OperationType",    operationType)
    message.setProperty("SF_PayloadFieldCount", fieldsToInclude.size().toString())

    return message
}

// ─── Helpers ─────────────────────────────────────────────────────────────────

/**
 * Convert yyyy-MM-dd (or dd/MM/yyyy) to OData v2 /Date(ms)/ format.
 */
private String toODataDate(String dateStr, String batchId) {
    if (!dateStr) return null
    try {
        Date d

        if (dateStr ==~ /\d{4}-\d{2}-\d{2}/) {
            d = Date.parse("yyyy-MM-dd", dateStr)
        } else if (dateStr ==~ /\d{2}\/\d{2}\/\d{4}/) {
            d = Date.parse("dd/MM/yyyy", dateStr)
        } else if (dateStr ==~ /\/Date\(\d+\)\//) {
            return dateStr  // already in OData format
        } else {
            log.warning("[$batchId] Unrecognised date format '$dateStr' – sending as string")
            return dateStr
        }

        return "/Date(${d.time})/"

    } catch (Exception e) {
        log.warning("[$batchId] Date conversion failed for '$dateStr': ${e.message}")
        return dateStr
    }
}

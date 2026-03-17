/**
 * CompareFields.groovy
 *
 * Step 3 of the SF-CPI Sync flow.
 *
 * Responsibilities:
 *   - Reads the current single Employee XML record from message body
 *     (already split by the General Splitter)
 *   - Reads the SuccessFactors OData JSON response stored in
 *     property SF_CurrentSFRecord (set by the Request-Reply to SF)
 *   - Performs a field-by-field comparison
 *   - Sets property SF_HasDifferences  = "true"  / "false"
 *   - Sets property SF_DiffFields      = comma-separated list of changed fields
 *   - Sets property SF_OperationType   = "INSERT" | "UPDATE" | "SKIP"
 *   - Preserves the original file record in SF_FileRecord property
 *     so the payload builder can reference it
 *
 * Field mapping (file column → SF OData field):
 *   userId            → userId
 *   firstName         → firstName
 *   lastName          → lastName
 *   email             → email
 *   department        → department
 *   jobTitle          → jobTitle
 *   hireDate          → hireDate
 *   location          → location
 *   managerId         → managerId  (manager/userId)
 *   costCenter        → costCenter
 *   employmentStatus  → status
 */

import com.sap.gateway.ip.core.customdev.util.Message
import groovy.json.JsonSlurper
import groovy.xml.XmlSlurper
import java.util.logging.Logger

def Logger log = Logger.getLogger("CompareFields.groovy")

// ── Fields to compare (fileFieldName → sfFieldPath) ──────────────────────────
final Map<String, String> FIELD_MAP = [
    firstName        : "firstName",
    lastName         : "lastName",
    email            : "email",
    department       : "department",
    jobTitle         : "jobTitle",
    hireDate         : "hireDate",
    location         : "location",
    managerId        : "manager.userId",   // nested OData field
    costCenter       : "costCenter",
    employmentStatus : "status"
]

// ── Fields to ignore during comparison (system-managed) ───────────────────────
final Set<String> IGNORE_FIELDS = ["lastModifiedDateTime", "createdDate", "lastModifiedBy"]

def Message processData(Message message) {

    String batchId = message.getProperty("SF_BatchId") as String

    // ── 1. Parse the file Employee record from body ───────────────────────
    String fileXml = message.getBody(String)
    if (!fileXml?.trim()) {
        throw new RuntimeException("[$batchId] CompareFields: message body is empty")
    }

    def fileEmployee
    try {
        fileEmployee = new XmlSlurper().parseText(fileXml)
    } catch (Exception e) {
        throw new RuntimeException("[$batchId] CompareFields: failed to parse file XML – ${e.message}", e)
    }

    String userId = fileEmployee.userId?.text()?.trim()
    if (!userId) {
        throw new RuntimeException("[$batchId] CompareFields: userId missing in file record")
    }

    message.setProperty("SF_UserId",     userId)
    message.setProperty("SF_FileRecord", fileXml)

    // ── 2. Parse SuccessFactors OData response ────────────────────────────
    String sfRawJson = message.getProperty("SF_CurrentSFRecord") as String

    // Handle "record not found" scenario (SF returns empty d.results array)
    if (!sfRawJson?.trim() || sfRawJson == "null") {
        log.info("[$batchId] userId=$userId – No SF record found → INSERT")
        setInsertResult(message, userId, batchId)
        return message
    }

    def sfJson
    try {
        sfJson = new JsonSlurper().parseText(sfRawJson)
    } catch (Exception e) {
        throw new RuntimeException("[$batchId] CompareFields: failed to parse SF JSON – ${e.message}", e)
    }

    // OData v2 response: { d: { results: [ {...} ] } }
    def sfResults = sfJson?.d?.results
    if (!sfResults || sfResults.isEmpty()) {
        log.info("[$batchId] userId=$userId – SF results empty → INSERT")
        setInsertResult(message, userId, batchId)
        return message
    }

    def sfRecord = sfResults[0]

    // ── 3. Compare fields ─────────────────────────────────────────────────
    List<String> diffFields = []
    Map<String, Map> diffDetails = [:]  // field → [file: ..., sf: ...]

    FIELD_MAP.each { fileField, sfPath ->
        String fileValue = fileEmployee."${fileField}"?.text()?.trim() ?: ""
        String sfValue   = resolveNestedPath(sfRecord, sfPath)?.trim() ?: ""

        // Normalise dates: strip time component for date-only fields
        if (fileField == "hireDate") {
            fileValue = normaliseDate(fileValue)
            sfValue   = normaliseDate(sfValue)
        }

        if (fileValue != sfValue) {
            diffFields << fileField
            diffDetails[fileField] = [file: fileValue, sf: sfValue]
            log.fine("[$batchId] userId=$userId field='$fileField' FILE='$fileValue' SF='$sfValue'")
        }
    }

    if (diffFields.isEmpty()) {
        log.info("[$batchId] userId=$userId – No differences found → SKIP")
        message.setProperty("SF_HasDifferences",  "false")
        message.setProperty("SF_DiffFields",       "")
        message.setProperty("SF_OperationType",    "SKIP")
        message.setProperty("SF_DiffDetails",      "{}")
    } else {
        log.info("[$batchId] userId=$userId – ${diffFields.size()} field(s) differ: $diffFields → UPDATE")
        message.setProperty("SF_HasDifferences",  "true")
        message.setProperty("SF_DiffFields",       diffFields.join(","))
        message.setProperty("SF_OperationType",    "UPDATE")
        message.setProperty("SF_DiffDetails",      groovy.json.JsonOutput.toJson(diffDetails))
    }

    return message
}

// ─── Helpers ─────────────────────────────────────────────────────────────────

private void setInsertResult(Message message, String userId, String batchId) {
    message.setProperty("SF_HasDifferences",  "true")
    message.setProperty("SF_DiffFields",       "ALL")
    message.setProperty("SF_OperationType",    "INSERT")
    message.setProperty("SF_DiffDetails",      "{}")
}

/**
 * Resolve a potentially nested path like "manager.userId" from a Map/JSONObject.
 */
private String resolveNestedPath(def obj, String path) {
    if (!obj || !path) return ""
    String[] parts = path.split("\\.")
    def current = obj
    for (String part : parts) {
        if (current == null) return ""
        current = current[part]
    }
    return current?.toString() ?: ""
}

/**
 * Normalise various date formats to yyyy-MM-dd for comparison.
 * Handles: ISO 8601, OData /Date(ms)/, and dd/MM/yyyy.
 */
private String normaliseDate(String raw) {
    if (!raw) return ""

    // OData /Date(1234567890000)/ format
    def odataMatch = raw =~ /\/Date\((\d+)\)\//
    if (odataMatch) {
        long ms = odataMatch[0][1] as Long
        return new Date(ms).format("yyyy-MM-dd")
    }

    // ISO with time: 2023-01-15T00:00:00 → 2023-01-15
    if (raw.contains("T")) {
        return raw.substring(0, raw.indexOf("T"))
    }

    // dd/MM/yyyy → yyyy-MM-dd
    def ddmmMatch = raw =~ /^(\d{2})\/(\d{2})\/(\d{4})$/
    if (ddmmMatch) {
        return "${ddmmMatch[0][3]}-${ddmmMatch[0][2]}-${ddmmMatch[0][1]}"
    }

    return raw
}

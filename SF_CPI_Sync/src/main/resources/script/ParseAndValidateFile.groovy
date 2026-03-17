/**
 * ParseAndValidateFile.groovy
 *
 * Step 1 of the SF-CPI Sync flow.
 *
 * Responsibilities:
 *   - Detect whether the inbound payload is CSV or XML
 *   - Parse CSV rows into a canonical XML structure
 *   - Validate mandatory fields (userId, firstName, lastName, email)
 *   - Reject the batch and raise an error if critical columns are missing
 *   - Set exchange properties used by downstream steps
 *
 * Canonical XML output (placed in message body):
 * <Employees batchId="..." totalRecords="..." source="FILE">
 *   <Employee>
 *     <userId>...</userId>
 *     <firstName>...</firstName>
 *     <lastName>...</lastName>
 *     <email>...</email>
 *     <department>...</department>
 *     <jobTitle>...</jobTitle>
 *     <hireDate>...</hireDate>
 *     <location>...</location>
 *     <managerId>...</managerId>
 *     <costCenter>...</costCenter>
 *     <employmentStatus>...</employmentStatus>
 *   </Employee>
 * </Employees>
 */

import com.sap.gateway.ip.core.customdev.util.Message
import java.util.logging.Logger
import groovy.xml.MarkupBuilder
import groovy.xml.XmlSlurper
import java.time.Instant

// ─── Logger ──────────────────────────────────────────────────────────────────
def Logger log = Logger.getLogger("ParseAndValidateFile.groovy")

// ─── Required CSV column headers ─────────────────────────────────────────────
final List<String> REQUIRED_COLUMNS = [
    "userId", "firstName", "lastName", "email"
]

// ─── All expected CSV columns (optional ones default to empty string) ─────────
final List<String> ALL_COLUMNS = [
    "userId", "firstName", "lastName", "email",
    "department", "jobTitle", "hireDate", "location",
    "managerId", "costCenter", "employmentStatus"
]

// ─── Main entry point called by SAP CPI ──────────────────────────────────────
def Message processData(Message message) {

    String batchId = "BATCH-" + Instant.now().toEpochMilli()
    message.setProperty("SF_BatchId", batchId)

    String contentType = message.getHeaders().get("CamelFileName", "") as String
    String rawBody     = message.getBody(String)

    if (!rawBody?.trim()) {
        throw new RuntimeException("[$batchId] Inbound file body is empty")
    }

    // ── Detect format ──────────────────────────────────────────────────────
    boolean isXml = rawBody.trim().startsWith("<")

    String canonicalXml
    int recordCount

    if (isXml) {
        log.info("[$batchId] Detected XML payload – validating structure")
        def result = parseXml(rawBody, batchId)
        canonicalXml  = result.xml
        recordCount   = result.count
    } else {
        log.info("[$batchId] Detected CSV payload – converting to XML")
        def result = parseCsv(rawBody, batchId)
        canonicalXml  = result.xml
        recordCount   = result.count
    }

    if (recordCount == 0) {
        throw new RuntimeException("[$batchId] File contains no employee records")
    }

    log.info("[$batchId] Parsed $recordCount records successfully")

    message.setBody(canonicalXml)
    message.setProperty("SF_BatchId",      batchId)
    message.setProperty("SF_RecordCount",  recordCount.toString())
    message.setProperty("SF_ProcessedCount", "0")
    message.setProperty("SF_UpdatedCount",   "0")
    message.setProperty("SF_InsertedCount",  "0")
    message.setProperty("SF_SkippedCount",   "0")
    message.setProperty("SF_ErrorCount",     "0")
    message.setHeader("Content-Type", "application/xml")

    return message
}

// ─── CSV Parser ───────────────────────────────────────────────────────────────
private Map parseCsv(String csv, String batchId) {

    List<String> lines = csv.readLines().findAll { it.trim() }

    if (lines.size() < 2) {
        throw new RuntimeException("[$batchId] CSV must have a header row and at least one data row")
    }

    // Parse header – handle BOM, quoted headers, and trailing spaces
    List<String> headers = lines[0]
        .replaceAll(/^\uFEFF/, "")  // remove BOM
        .split(",")
        .collect { it.trim().replaceAll(/^"|"$/, "") }

    // Validate required columns exist
    REQUIRED_COLUMNS.each { col ->
        if (!headers.contains(col)) {
            throw new RuntimeException("[$batchId] Required column '$col' is missing from CSV header: ${headers}")
        }
    }

    def writer  = new StringWriter()
    def builder = new MarkupBuilder(writer)

    int count = 0
    List<Map<String, String>> errors = []

    builder.Employees(batchId: batchId, source: "FILE") {
        lines[1..-1].eachWithIndex { line, idx ->

            if (!line.trim()) return  // skip blank lines

            List<String> values = parseCsvLine(line)

            if (values.size() < headers.size()) {
                errors << [row: idx + 2, issue: "Column count mismatch (expected ${headers.size()}, got ${values.size()})"]
                return
            }

            Map<String, String> row = [:]
            headers.eachWithIndex { h, i -> row[h] = values[i]?.trim() ?: "" }

            // Validate mandatory field values (not just presence of column)
            List<String> missing = REQUIRED_COLUMNS.findAll { !row[it] }
            if (missing) {
                errors << [row: idx + 2, issue: "Missing values for required fields: $missing"]
                return
            }

            Employee {
                ALL_COLUMNS.each { col ->
                    "${col}"(escapeXml(row.getOrDefault(col, "")))
                }
                // Preserve any extra columns from the file as dynamic elements
                row.each { k, v ->
                    if (!ALL_COLUMNS.contains(k)) {
                        "${k}"(escapeXml(v))
                    }
                }
            }
            count++
        }
    }

    if (errors) {
        log.warning("[$batchId] ${errors.size()} row(s) skipped due to validation errors: $errors")
    }

    return [xml: writer.toString(), count: count]
}

// ─── XML Parser / Validator ───────────────────────────────────────────────────
private Map parseXml(String xml, String batchId) {

    def root = new XmlSlurper().parseText(xml)

    // Normalise: accept either <Employees><Employee> or <root><Employee>
    def employees = root.name() == "Employees" ? root.Employee : root.Employee

    def writer  = new StringWriter()
    def builder = new MarkupBuilder(writer)

    int count = 0

    builder.Employees(batchId: batchId, source: "FILE") {
        employees.each { emp ->
            // Validate required fields
            List<String> missing = REQUIRED_COLUMNS.findAll { !emp."${it}"?.text()?.trim() }
            if (missing) {
                log.warning("[$batchId] Skipping record – missing required fields: $missing")
                return
            }
            Employee {
                ALL_COLUMNS.each { col ->
                    "${col}"(escapeXml(emp."${col}"?.text()?.trim() ?: ""))
                }
            }
            count++
        }
    }

    return [xml: writer.toString(), count: count]
}

// ─── Helpers ─────────────────────────────────────────────────────────────────

/**
 * RFC-4180-compliant CSV line splitter – handles quoted fields containing commas
 */
private List<String> parseCsvLine(String line) {
    List<String> result = []
    boolean inQuote = false
    StringBuilder current = new StringBuilder()

    line.each { ch ->
        if (ch == '"') {
            inQuote = !inQuote
        } else if (ch == ',' && !inQuote) {
            result << current.toString()
            current = new StringBuilder()
        } else {
            current.append(ch)
        }
    }
    result << current.toString()
    return result
}

private String escapeXml(String value) {
    return value
        ?.replace("&",  "&amp;")
        ?.replace("<",  "&lt;")
        ?.replace(">",  "&gt;")
        ?.replace("\"", "&quot;")
        ?.replace("'",  "&apos;") ?: ""
}

# SAP CPI – SuccessFactors Sync Integration

**iFlow Name:** `SF_CPI_SuccessFactors_Sync`
**Version:** 1.0.0
**Package:** SuccessFactors Integrations

---

## Overview

This SAP Cloud Platform Integration (CPI) iFlow synchronises employee data between a flat file source (CSV or XML) and **SAP SuccessFactors** using the OData v2 API.

### Flow Summary

```
SFTP File → Parse/Validate → Split Records
    → [per record] Fetch from SF OData
    → Compare file fields vs SF fields
    → If changed: Build Upsert Payload → POST/PATCH to SF OData
    → Audit Log
    → Aggregate → Summary Notification
```

---

## Integration Flow Steps

| Step | Component | Description |
|------|-----------|-------------|
| 1 | Scheduler / Timer | Triggers at configured cron interval |
| 2 | SFTP Adapter | Reads CSV or XML employee file from inbound directory |
| 3 | `ParseAndValidateFile.groovy` | Parses CSV/XML → canonical `<Employees>` XML; validates required fields |
| 4 | General Splitter | Splits into individual `<Employee>` messages |
| 5 | SF OData Adapter (Query) | Fetches current record from SuccessFactors by `userId` |
| 6 | `CompareFields.groovy` | Compares file fields against SF fields; sets diff flags |
| 7 | Exclusive Gateway | Routes: **changes found** → upsert; **no changes** → skip |
| 8 | `BuildUpsertPayload.groovy` | Builds JSON payload for SF OData UPSERT |
| 9 | SF OData Adapter (Upsert) | POST (INSERT) or PATCH/MERGE (UPDATE) to SuccessFactors |
| 10 | `WriteAuditLog.groovy` | Records per-record outcome to Message Processing Log |
| 11 | Aggregator | Collects all split results |
| 12 | `SendSummaryNotification.groovy` | Sends batch summary email and final MPL entry |

---

## File Structure

```
SF_CPI_Sync/
├── META-INF/
│   └── MANIFEST.MF
└── src/main/resources/
    ├── scenarioflows/integrationflow/
    │   └── SF_CPI_SuccessFactors_Sync.iflw     ← iFlow definition (BPMN2 XML)
    ├── script/
    │   ├── ParseAndValidateFile.groovy          ← CSV/XML → canonical XML
    │   ├── CompareFields.groovy                 ← Field-by-field comparison
    │   ├── BuildUpsertPayload.groovy            ← Build SF OData JSON body
    │   ├── WriteAuditLog.groovy                 ← Per-record MPL logging
    │   ├── HandleError.groovy                   ← Error sub-process handler
    │   └── SendSummaryNotification.groovy       ← Batch summary + email
    ├── mapping/
    │   ├── SFODataToCanonical.xsl               ← SF Atom XML → canonical XML
    │   └── CanonicalToSFUpsert.xsl              ← Canonical XML → SF Atom entry
    ├── xsd/
    │   └── EmployeeCanonical.xsd                ← Schema for canonical XML
    ├── sample/
    │   ├── employees_sample.csv                 ← Sample CSV input file
    │   └── employees_sample.xml                 ← Sample XML input file
    └── parameter.prop                           ← Externalized parameters
```

---

## Configuration

### 1. Externalized Parameters (`parameter.prop`)

| Parameter | Description | Example |
|-----------|-------------|---------|
| `sf.scheduler.cron` | Quartz cron for trigger | `0 0 2 * * ?` |
| `sf.system.id` | CPI connectivity alias for SF | `SF_PROD` |
| `sf.company.id` | SuccessFactors company ID | `ACME_CORP` |
| `sf.entity.name` | OData entity name | `PerPerson` |
| `sf.query.fields` | Fields to fetch from SF | `userId,firstName,...` |
| `sf.base.url` | SF API base URL | `https://api4.successfactors.com` |
| `sftp.host` | SFTP server hostname | `sftp.example.com` |
| `sftp.port` | SFTP port | `22` |
| `sftp.user` | SFTP username | `sftpuser` |
| `sftp.inbound.directory` | Inbound file directory | `/inbound/sf_sync` |
| `sftp.inbound.filename` | File glob pattern | `employees*.csv` |
| `sftp.file.type` | `CSV` or `XML` | `CSV` |
| `sftp.archive.directory` | Successful file archive | `/archive/sf_sync` |
| `sftp.error.directory` | Failed file destination | `/error/sf_sync` |
| `notification.email.to` | Alert recipients | `team@example.com` |

### 2. Security Material (SAP CPI Secure Store)

| Alias | Type | Used For |
|-------|------|----------|
| `SF_PROD` | OAuth2 SAML Bearer | SuccessFactors API authentication |
| `SFTP_INBOUND_CRED` | SSH Key / Password | SFTP server authentication |
| `MAIL_SMTP_CRED` | Username/Password | SMTP server for notifications |

### 3. SuccessFactors System Alias

In CPI Monitor → **Manage Security → Connectivity Tests**, create an alias pointing to your SF tenant with OAuth2 SAML Bearer Assertion authentication.

---

## Input File Formats

### CSV Format

```csv
userId,firstName,lastName,email,department,jobTitle,hireDate,location,managerId,costCenter,employmentStatus
EMP001,John,Doe,john.doe@company.com,Engineering,Developer,2020-03-15,New York,MGR001,CC-001,Active
```

**Required columns:** `userId`, `firstName`, `lastName`, `email`
**Optional columns:** All others default to empty if omitted
**Date format:** `yyyy-MM-dd` preferred; `dd/MM/yyyy` also accepted

### XML Format

```xml
<Employees>
  <Employee>
    <userId>EMP001</userId>
    <firstName>John</firstName>
    <lastName>Doe</lastName>
    <email>john.doe@company.com</email>
    <department>Engineering</department>
    <hireDate>2020-03-15</hireDate>
    <!-- ... other optional fields ... -->
  </Employee>
</Employees>
```

---

## Field Comparison Logic

The `CompareFields.groovy` script compares the following fields:

| File Column | SF OData Field | Notes |
|-------------|----------------|-------|
| `firstName` | `firstName` | Case-sensitive |
| `lastName` | `lastName` | Case-sensitive |
| `email` | `email` | Case-sensitive |
| `department` | `department` | |
| `jobTitle` | `jobTitle` | |
| `hireDate` | `hireDate` | Normalised to `yyyy-MM-dd` before compare |
| `location` | `location` | |
| `managerId` | `manager.userId` | Nested OData navigation property |
| `costCenter` | `costCenter` | |
| `employmentStatus` | `status` | Field name differs in SF |

**Outcome flags set as exchange properties:**

| Property | Values | Description |
|----------|--------|-------------|
| `SF_HasDifferences` | `true` / `false` | Whether any field changed |
| `SF_OperationType` | `INSERT` / `UPDATE` / `SKIP` | Action to take |
| `SF_DiffFields` | Comma-separated list | Which fields changed |
| `SF_DiffDetails` | JSON object | Old/new values per field |

---

## Upsert Logic

| Scenario | SF Record Exists? | Action |
|----------|-------------------|--------|
| New employee in file | No | **INSERT** – POST all non-empty fields |
| Employee changed in file | Yes, fields differ | **UPDATE** – PATCH only changed fields + `userId` |
| Employee unchanged | Yes, fields identical | **SKIP** – No SF call made |

---

## Monitoring

### SAP CPI Monitor

1. Go to **Monitor → Integrations → Monitor Message Processing**
2. Filter by Integration Flow: `SF_CPI_SuccessFactors_Sync`
3. Click a message to view:
   - **Custom Header Properties**: batch status, counts
   - **Attachments**: per-record audit logs, batch summary, error details

### Message Properties

| Property | Description |
|----------|-------------|
| `SF_BatchId` | Unique batch identifier (timestamp-based) |
| `SF_RecordCount` | Total records in input file |
| `SF_ProcessedCount` | Records processed so far |
| `SF_InsertedCount` | Records inserted into SF |
| `SF_UpdatedCount` | Records updated in SF |
| `SF_SkippedCount` | Records identical – no change |
| `SF_ErrorCount` | Records that failed |
| `SF_BatchStatus` | `SUCCESS` / `PARTIAL` / `FAILED` |

---

## Error Handling

The `HandleError.groovy` error sub-process:
1. Logs full exception details to MPL attachment
2. Sets custom header properties for monitoring
3. Sends email alert (if Mail adapter is configured)
4. Marks record as `ERROR` – does **not** stop the entire batch
5. Remaining records continue processing

---

## Deployment

1. Import `SF_CPI_Sync` package into your CPI tenant
2. Configure `parameter.prop` values for your environment
3. Store credentials in Secure Parameter Store
4. Configure SFTP connectivity test
5. Configure SuccessFactors system alias
6. Deploy the iFlow
7. Drop a sample CSV/XML file onto the SFTP inbound directory to test

---

## SuccessFactors OData v2 API Reference

| Operation | HTTP Method | Endpoint |
|-----------|-------------|----------|
| Query single record | GET | `/odata/v2/PerPerson('userId')` |
| Insert new record | POST | `/odata/v2/PerPerson` |
| Update record | PATCH + `x-http-method: MERGE` | `/odata/v2/PerPerson('userId')` |
| Upsert (SF adapter) | `operationType=UPSERT` | Handled by SF CPI adapter |

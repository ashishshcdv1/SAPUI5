<?xml version="1.0" encoding="UTF-8"?>
<!--
  CanonicalToSFUpsert.xsl

  Transforms the canonical Employee XML into a SuccessFactors OData v2
  Atom ENTRY format suitable for POST (INSERT) or MERGE (UPDATE) requests
  when not using the SF CPI adapter's built-in JSON mode.

  Input  (Canonical single record):
    <Employee>
      <userId>user123</userId>
      <firstName>John</firstName>
      ...
    </Employee>

  Output (SF OData Atom Entry):
    <entry xmlns="http://www.w3.org/2005/Atom" ...>
      <content type="application/xml">
        <m:properties>
          <d:userId>user123</d:userId>
          <d:firstName>John</d:firstName>
          ...
        </m:properties>
      </content>
    </entry>
-->
<xsl:stylesheet
    version="1.0"
    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
    xmlns:d="http://schemas.microsoft.com/ado/2007/08/dataservices"
    xmlns:m="http://schemas.microsoft.com/ado/2007/08/dataservices/metadata">

  <xsl:output method="xml" encoding="UTF-8" indent="yes"/>

  <xsl:param name="entityType"    select="'SFOData.PerPerson'"/>
  <xsl:param name="entitySetUrl"  select="''"/>
  <xsl:param name="operationType" select="'INSERT'"/>

  <!-- ─── Root ──────────────────────────────────────────────────────────── -->
  <xsl:template match="/Employee">
    <entry xmlns="http://www.w3.org/2005/Atom"
           xmlns:d="http://schemas.microsoft.com/ado/2007/08/dataservices"
           xmlns:m="http://schemas.microsoft.com/ado/2007/08/dataservices/metadata">
      <id>
        <xsl:value-of select="concat($entitySetUrl, &quot;('&quot;, userId, &quot;')&quot;)"/>
      </id>
      <title type="text"/>
      <updated><xsl:value-of select="''"/></updated>
      <author><name/></author>
      <content type="application/xml">
        <m:properties>
          <d:userId><xsl:value-of select="userId"/></d:userId>
          <xsl:if test="firstName != ''">
            <d:firstName><xsl:value-of select="firstName"/></d:firstName>
          </xsl:if>
          <xsl:if test="lastName != ''">
            <d:lastName><xsl:value-of select="lastName"/></d:lastName>
          </xsl:if>
          <xsl:if test="email != ''">
            <d:email><xsl:value-of select="email"/></d:email>
          </xsl:if>
          <xsl:if test="department != ''">
            <d:department><xsl:value-of select="department"/></d:department>
          </xsl:if>
          <xsl:if test="jobTitle != ''">
            <d:jobTitle><xsl:value-of select="jobTitle"/></d:jobTitle>
          </xsl:if>
          <xsl:if test="hireDate != ''">
            <d:hireDate m:type="Edm.DateTime">
              <xsl:value-of select="hireDate"/>
            </d:hireDate>
          </xsl:if>
          <xsl:if test="location != ''">
            <d:location><xsl:value-of select="location"/></d:location>
          </xsl:if>
          <xsl:if test="managerId != ''">
            <d:managerId><xsl:value-of select="managerId"/></d:managerId>
          </xsl:if>
          <xsl:if test="costCenter != ''">
            <d:costCenter><xsl:value-of select="costCenter"/></d:costCenter>
          </xsl:if>
          <xsl:if test="employmentStatus != ''">
            <d:status><xsl:value-of select="employmentStatus"/></d:status>
          </xsl:if>
        </m:properties>
      </content>
    </entry>
  </xsl:template>

</xsl:stylesheet>

<?xml version="1.0" encoding="UTF-8"?>
<!--
  SFODataToCanonical.xsl

  Transforms the SuccessFactors OData v2 XML response (Atom feed format)
  into the canonical Employees/Employee XML structure used throughout
  the SF-CPI Sync flow for field comparison.

  Input  (SF OData Atom):
    <feed xmlns="http://www.w3.org/2005/Atom"
          xmlns:d="http://schemas.microsoft.com/ado/2007/08/dataservices"
          xmlns:m="http://schemas.microsoft.com/ado/2007/08/dataservices/metadata">
      <entry>
        <content type="application/xml">
          <m:properties>
            <d:userId>user123</d:userId>
            <d:firstName>John</d:firstName>
            ...
          </m:properties>
        </content>
      </entry>
    </feed>

  Output (Canonical):
    <Employees source="SUCCESSFACTORS">
      <Employee>
        <userId>user123</userId>
        <firstName>John</firstName>
        ...
      </Employee>
    </Employees>
-->
<xsl:stylesheet
    version="2.0"
    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
    xmlns:atom="http://www.w3.org/2005/Atom"
    xmlns:d="http://schemas.microsoft.com/ado/2007/08/dataservices"
    xmlns:m="http://schemas.microsoft.com/ado/2007/08/dataservices/metadata"
    exclude-result-prefixes="atom d m">

  <xsl:output method="xml" encoding="UTF-8" indent="yes"/>

  <!-- ─── Root match ─────────────────────────────────────────────────────── -->
  <xsl:template match="/">
    <Employees source="SUCCESSFACTORS">
      <xsl:apply-templates select="//atom:entry"/>
    </Employees>
  </xsl:template>

  <!-- ─── Per entry ─────────────────────────────────────────────────────── -->
  <xsl:template match="atom:entry">
    <xsl:variable name="props" select=".//m:properties"/>
    <Employee>
      <userId>
        <xsl:value-of select="$props/d:userId"/>
      </userId>
      <firstName>
        <xsl:value-of select="$props/d:firstName"/>
      </firstName>
      <lastName>
        <xsl:value-of select="$props/d:lastName"/>
      </lastName>
      <email>
        <xsl:value-of select="$props/d:email"/>
      </email>
      <department>
        <xsl:value-of select="$props/d:department"/>
      </department>
      <jobTitle>
        <xsl:value-of select="$props/d:jobTitle"/>
      </jobTitle>
      <hireDate>
        <!-- Convert OData /Date(ms)/ to yyyy-MM-dd if present -->
        <xsl:call-template name="formatDate">
          <xsl:with-param name="rawDate" select="$props/d:hireDate"/>
        </xsl:call-template>
      </hireDate>
      <location>
        <xsl:value-of select="$props/d:location"/>
      </location>
      <managerId>
        <!-- Manager is a navigation property in SF – resolve userId -->
        <xsl:value-of select="$props/d:managerId | .//d:manager/d:userId"/>
      </managerId>
      <costCenter>
        <xsl:value-of select="$props/d:costCenter"/>
      </costCenter>
      <employmentStatus>
        <xsl:value-of select="$props/d:status"/>
      </employmentStatus>
    </Employee>
  </xsl:template>

  <!-- ─── Date formatter (strips time component) ─────────────────────────── -->
  <xsl:template name="formatDate">
    <xsl:param name="rawDate"/>
    <xsl:choose>
      <!-- ISO datetime: take date part only -->
      <xsl:when test="contains($rawDate, 'T')">
        <xsl:value-of select="substring-before($rawDate, 'T')"/>
      </xsl:when>
      <!-- OData /Date(ms)/ – cannot convert in XSLT 1.0; pass through -->
      <xsl:when test="starts-with($rawDate, '/Date(')">
        <xsl:value-of select="$rawDate"/>
      </xsl:when>
      <xsl:otherwise>
        <xsl:value-of select="$rawDate"/>
      </xsl:otherwise>
    </xsl:choose>
  </xsl:template>

</xsl:stylesheet>

<?xml version="1.0" encoding="UTF-8"?>
<databaseChangeLog
    xmlns="http://www.liquibase.org/xml/ns/dbchangelog"
    xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
    xsi:schemaLocation="http://www.liquibase.org/xml/ns/dbchangelog
    http://www.liquibase.org/xml/ns/dbchangelog/dbchangelog-4.4.xsd">

    <#if includeInitChangeSet>
    <changeSet id="${changeSetPrefix}-init" author="baobab-engine" failOnError="true">
        <preConditions onFail="MARK_RAN">
            <not><tableExists tableName="${tableName}"/></not>
        </preConditions>
        <createTable tableName="${tableName}">
            <column name="id" type="uuid">
                <constraints primaryKey="true" nullable="false"/>
            </column>
            <column name="name" type="varchar(140)">
                <constraints nullable="false"/>
            </column>
            <column name="tenant_id" type="varchar(140)">
                <constraints nullable="false"/>
            </column>
            <column name="owner" type="varchar(140)"/>
            <column name="created_at" type="timestamp with time zone">
                <constraints nullable="false"/>
            </column>
            <column name="modified_at" type="timestamp with time zone">
                <constraints nullable="false"/>
            </column>
            <column name="created_by" type="varchar(140)"/>
            <column name="modified_by" type="varchar(140)"/>
            <column name="docstatus" type="integer">
                <constraints nullable="false"/>
            </column>
            <column name="version" type="integer">
                <constraints nullable="false"/>
            </column>
            <column name="additional_data" type="${additionalDataSqlType}">
                <constraints nullable="false"/>
            </column>
        </createTable>
        <createIndex indexName="idx_${name?lower_case}_tenant_name" tableName="${tableName}" unique="true">
            <column name="tenant_id"/>
            <column name="name"/>
        </createIndex>
        <sql dbms="postgresql">
            CREATE INDEX IF NOT EXISTS idx_${name?lower_case}_add_data ON "${tableName}" USING GIN (additional_data);
        </sql>
    </changeSet>
    </#if>

    <#-- One changeset per retype, stamped to the millisecond, so changing a type back soon after is a new change. -->
    <#list retypedFields![] as field>
    <changeSet id="${changeSetPrefix}-retype-${field.dbColumnName}-${retypeStamp}" author="baobab-engine" failOnError="true">
        <renameColumn tableName="${tableName}" oldColumnName="${field.dbColumnName}" newColumnName="__del_${retypeStamp}_${field.dbColumnName}"/>
        <addColumn tableName="${tableName}">
            <column name="${field.dbColumnName}" type="${field.sqlType}"/>
        </addColumn>
    </changeSet>
    </#list>

    <#-- A change of decimal places keeps the values: the column is altered in place. -->
    <#list rescaledFields![] as field>
    <changeSet id="${changeSetPrefix}-rescale-${field.dbColumnName}-${retypeStamp}" author="baobab-engine" failOnError="true">
        <modifyDataType tableName="${tableName}" columnName="${field.dbColumnName}" newDataType="${field.sqlType}"/>
    </changeSet>
    </#list>

    <#if (newFields?size > 0) || (retiredFields?size > 0) || (includeForeignKeys && ((linkForeignKeys?size > 0) || childForeignKeyMissing))>
    <changeSet id="${changeSetPrefix}-columns" author="baobab-engine" failOnError="true"<#if syncChangeSetRunOnChange> runOnChange="true"</#if>>
        <#list newFields as field>
        <addColumn tableName="${tableName}">
            <column name="${field.dbColumnName}" type="${field.sqlType}"/>
        </addColumn>
        </#list>

        <#if includeForeignKeys>
        <#list linkForeignKeys as foreignKey>
        <addForeignKeyConstraint
                baseTableName="${foreignKey.baseTableName}"
                baseColumnNames="${foreignKey.baseColumnName}"
                constraintName="${foreignKey.constraintName}"
                referencedTableName="${foreignKey.referencedTableName}"
                referencedColumnNames="id"/>
        </#list>

        <#if childRelation?? && childForeignKeyMissing>
        <addForeignKeyConstraint
                baseTableName="${tableName}"
                baseColumnNames="parent_id"
                constraintName="fk_${name?lower_case}_parent"
                referencedTableName="${childRelation.parentTableName}"
                referencedColumnNames="id"
                onDelete="CASCADE"/>
        </#if>
        </#if>
         
        <#list retiredFields as retired>
        <renameColumn tableName="${tableName}" oldColumnName="${retired}" newColumnName="__del_${timestamp}_${retired}"/>
        </#list>
    </changeSet>
    </#if>

    <#if treeStatistics!false>
    <changeSet id="${changeSetPrefix}-tree-statistics" author="baobab-engine" dbms="postgresql" failOnError="true">
        <sql>ALTER TABLE "${tableName}" ALTER COLUMN tree_path SET STATISTICS 1000</sql>
    </changeSet>
    </#if>

    <#-- Field indexes follow the indexed and unique flags. Runtime sync only; app changelogs never carry them.
         PostgreSQL builds the new index concurrently first and then drops the old one concurrently, so reads and writes
         keep going on large tables; an index being replaced on a retyped column is dropped first. -->
    <#if (dropIndexes![])?has_content || (createIndexes![])?has_content>
    <#assign creatingNames = (createIndexes![])?map(index -> index.indexName)>
    <#list dropIndexes![] as indexName>
    <#if creatingNames?seq_contains(indexName)>
    <changeSet id="${changeSetPrefix}-drop-${indexName}-pg-${retypeStamp}" author="baobab-engine" dbms="postgresql" runInTransaction="false" failOnError="true">
        <sql>DROP INDEX CONCURRENTLY IF EXISTS "${indexName}"</sql>
    </changeSet>
    </#if>
    </#list>
    <#list createIndexes![] as index>
    <#if index.clearBlanks>
    <changeSet id="${changeSetPrefix}-blanks-${index.indexName}-pg-${retypeStamp}" author="baobab-engine" dbms="postgresql" failOnError="true">
        <update tableName="${tableName}">
            <column name="${index.column}" valueComputed="NULL"/>
            <where>${index.column} = ''</where>
        </update>
    </changeSet>
    </#if>
    <changeSet id="${changeSetPrefix}-create-${index.indexName}-pg-${retypeStamp}" author="baobab-engine" dbms="postgresql" runInTransaction="false" failOnError="true">
        <sql>CREATE <#if index.unique>UNIQUE </#if>INDEX CONCURRENTLY IF NOT EXISTS "${index.indexName}" ON "${tableName}" (<#list index.columns as column>${column}<#sep>, </#sep></#list>)</sql>
    </changeSet>
    </#list>
    <#list dropIndexes![] as indexName>
    <#if !creatingNames?seq_contains(indexName)>
    <changeSet id="${changeSetPrefix}-drop-${indexName}-pg-${retypeStamp}" author="baobab-engine" dbms="postgresql" runInTransaction="false" failOnError="true">
        <sql>DROP INDEX CONCURRENTLY IF EXISTS "${indexName}"</sql>
    </changeSet>
    </#if>
    </#list>
    <changeSet id="${changeSetPrefix}-indexes-${retypeStamp}" author="baobab-engine" dbms="!postgresql" failOnError="true">
        <#list dropIndexes![] as indexName>
        <dropIndex tableName="${tableName}" indexName="${indexName}"/>
        </#list>
        <#list createIndexes![] as index>
        <#if index.clearBlanks>
        <update tableName="${tableName}">
            <column name="${index.column}" valueComputed="NULL"/>
            <where>${index.column} = ''</where>
        </update>
        </#if>
        <createIndex indexName="${index.indexName}" tableName="${tableName}" unique="${index.unique?c}">
            <#list index.columns as column>
            <column name="${column}"/>
            </#list>
        </createIndex>
        </#list>
    </changeSet>
    </#if>

    <#-- Base indexes (rows by record, newest-first order). PostgreSQL builds them without blocking writes. -->
    <#list baseIndexes![] as index>
    <#if index.trigram>
    <changeSet id="${changeSetPrefix}-${index.indexName}-pg-${retypeStamp}" author="baobab-engine" dbms="postgresql" runInTransaction="false" failOnError="true">
        <preConditions onFail="MARK_RAN"><sqlCheck expectedResult="1">SELECT COUNT(*) FROM pg_opclass WHERE opcname = 'gin_trgm_ops' AND pg_opclass_is_visible(oid)</sqlCheck></preConditions>
        <sql>CREATE INDEX CONCURRENTLY IF NOT EXISTS ${index.indexName} ON "${tableName}" USING gin (LOWER(<#if index.expression??>${index.expression}<#else>${index.column}::text</#if>) gin_trgm_ops)</sql>
    </changeSet>
    <#else>
    <changeSet id="${changeSetPrefix}-${index.indexName}-pg-${retypeStamp}" author="baobab-engine" dbms="postgresql" runInTransaction="false" failOnError="true">
        <sql>CREATE INDEX CONCURRENTLY IF NOT EXISTS ${index.indexName} ON "${tableName}" (<#list index.columns as column>${column}<#if index.pgOpclass?? && column == index.column> ${index.pgOpclass}</#if><#sep>, </#sep></#list>)</sql>
    </changeSet>
    <changeSet id="${changeSetPrefix}-${index.indexName}-${retypeStamp}" author="baobab-engine" dbms="!postgresql" failOnError="true">
        <createIndex indexName="${index.indexName}" tableName="${tableName}">
            <#list index.columns as column>
            <column name="${column}"/>
            </#list>
        </createIndex>
    </changeSet>
    </#if>
    </#list>
</databaseChangeLog>

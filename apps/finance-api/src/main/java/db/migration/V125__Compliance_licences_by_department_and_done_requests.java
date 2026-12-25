// CA&C: licences by department with the licences, permits and insurance each department needs, evidence and legal documents, renewal history, and requests logged as already done.
package db.migration;

import java.sql.PreparedStatement;
import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V125__Compliance_licences_by_department_and_done_requests extends BaseJavaMigration {

    private static final String DEPARTMENTS = "'HSE','QUALITY','PRODUCTION','LOGISTICS','HR','FINANCE','IT','CORPORATE','INSURANCE'";

    private static final String[] SQL = {
            "ALTER TABLE compliance.requests ADD COLUMN done_on date",
            "ALTER TABLE compliance.requests ALTER COLUMN approver_id DROP NOT NULL",
            "ALTER TABLE compliance.requests ALTER COLUMN approver_name DROP NOT NULL",
            "ALTER TABLE compliance.requests DROP CONSTRAINT requests_check",
            "ALTER TABLE compliance.requests ADD CONSTRAINT requests_check CHECK (approver_id IS NULL OR (approver_id <> created_by AND approver_id <> owner_id))",
            """
            ALTER TABLE compliance.requests ADD CONSTRAINT requests_approver_check
              CHECK ((approver_id IS NULL) = (approver_name IS NULL) AND (approver_id IS NOT NULL OR done_on IS NOT NULL))
            """,
            "ALTER TABLE compliance.requests DROP CONSTRAINT requests_check2",
            """
            ALTER TABLE compliance.requests ADD CONSTRAINT requests_check2
              CHECK (status NOT IN ('IN_PROGRESS','EVIDENCE_NEEDED','COMPLETED') OR approved_at IS NOT NULL OR done_on IS NOT NULL)
            """,
            "ALTER TABLE compliance.requests ADD CONSTRAINT requests_done_check CHECK (done_on IS NULL OR status IN ('EVIDENCE_NEEDED','COMPLETED','CANCELLED'))",
            """
            CREATE TABLE compliance.licence_types (
              id          uuid     PRIMARY KEY,
              department  text     NOT NULL CHECK (department IN (""" + DEPARTMENTS + """
            )),
              name        text     NOT NULL CHECK (length(name) BETWEEN 2 AND 160),
              authority   text     NOT NULL CHECK (length(authority) BETWEEN 2 AND 160),
              purpose     text     CHECK (purpose IS NULL OR length(purpose) <= 1000),
              supporting  text     CHECK (supporting IS NULL OR length(supporting) <= 200),
              law         text     CHECK (law IS NULL OR length(law) <= 200),
              position    integer  NOT NULL,
              active      boolean  NOT NULL DEFAULT true,
              UNIQUE (department, name)
            )
            """,
            "ALTER TABLE compliance.licences ADD COLUMN department text CHECK (department IS NULL OR department IN (" + DEPARTMENTS + "))",
            "ALTER TABLE compliance.licences ADD COLUMN type_id uuid REFERENCES compliance.licence_types (id)",
            "ALTER TABLE compliance.licences ADD COLUMN about text CHECK (about IS NULL OR length(about) <= 1000)",
            "CREATE INDEX ix_licences_department ON compliance.licences (department)",
            "ALTER TABLE compliance.licence_files ADD COLUMN kind text NOT NULL DEFAULT 'EVIDENCE' CHECK (kind IN ('EVIDENCE','LEGAL'))",
            """
            CREATE TABLE compliance.licence_terms (
              id            uuid         PRIMARY KEY,
              licence_id    uuid         NOT NULL REFERENCES compliance.licences (id),
              reference_no  text         CHECK (reference_no IS NULL OR length(reference_no) <= 80),
              issued_on     date,
              expires_on    date,
              renewed_at    timestamptz  NOT NULL,
              renewed_by    text         NOT NULL,
              renewed_name  text         NOT NULL,
              note          text         CHECK (note IS NULL OR length(note) <= 500)
            )
            """,
            "CREATE INDEX ix_licence_terms ON compliance.licence_terms (licence_id, renewed_at)",
            """
            CREATE FUNCTION compliance.keep_licence_term() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
              RAISE EXCEPTION 'Licence history is never changed or deleted' USING ERRCODE = 'P0001';
            END $$
            """,
            "CREATE TRIGGER licence_terms_keep BEFORE UPDATE OR DELETE ON compliance.licence_terms FOR EACH ROW EXECUTE FUNCTION compliance.keep_licence_term()",
    };

    private static final String[][] TYPES = {
            {"HSE", "Environmental Permit", "Environmental Protection Authority (EPA)", "Authorises an undertaking subject to applicable environmental assessment and permit conditions.", null, null},
            {"HSE", "Environmental Assessment / Environmental Impact Assessment approval, where required", "EPA", "Environmental assessment of activities with potential environmental impacts.", null, null},
            {"HSE", "Environmental Permit renewal or amendment, where applicable", "EPA", "Renewal or amendment where required by the permit and applicable requirements.", null, null},
            {"HSE", "Environmental management and monitoring approvals or submissions, where required", "EPA", "Monitoring and reporting on emissions, dust, noise, waste and other environmental impacts.", null, null},
            {"HSE", "Hazardous waste permits or approvals, where applicable", "EPA", "Regulates applicable hazardous waste handling, storage, transportation and disposal activities.", null, null},
            {"HSE", "Factory registration certificate", "Department of Factories Inspectorate (DFI)", "Annual registration of factory premises under the applicable factory legislation.", null, null},
            {"HSE", "Fire Certificate / Fire Permit", "Ghana National Fire Service (GNFS)", "Confirms compliance with applicable fire safety requirements.", null, null},
            {"HSE", "Fire safety inspection and approval", "GNFS", "Inspection of premises and relevant fire safety arrangements.", null, null},
            {"HSE", "Occupational health and safety inspection requirements", "DFI", "Workplace safety inspections and compliance with applicable occupational safety requirements.", null, null},
            {"HSE", "Boiler, pressure vessel and lifting equipment examination certificates, where applicable", "DFI / relevant competent inspection bodies", "Demonstrates that applicable equipment has undergone required statutory examination and testing.", null, null},
            {"HSE", "Environmental and occupational health monitoring reports", "EPA / DFI, as applicable", "Evidence of environmental and workplace monitoring.", null, null},
            {"QUALITY", "Cement Manufacturer Registration", "Cement Manufacturing Development Committee", "Registration required for cement manufacturers under L.I. 2480.", null, "L.I. 2480"},
            {"QUALITY", "Licence to Manufacture Cement", "Relevant Ministry / Cement Manufacturing Development Committee process", "Authorisation required under the cement manufacturing regulatory framework.", null, null},
            {"QUALITY", "Product Certification / Licence to Use the Standard Mark", "Ghana Standards Authority (GSA)", "Demonstrates that cement products meet applicable Ghanaian standards and certification requirements.", null, null},
            {"QUALITY", "Product standard conformity approvals", "GSA", "Confirms that the company's cement products meet applicable product standards.", null, null},
            {"QUALITY", "Product testing and sampling requirements", "GSA", "Supports product conformity assessment and regulatory testing.", null, null},
            {"QUALITY", "Calibration and verification certificates for laboratory equipment", "GSA / accredited calibration providers", "Ensures laboratory measuring instruments provide reliable results.", null, null},
            {"QUALITY", "Weighbridge verification certificate", "GSA – Legal Metrology", "Confirms the accuracy of weighbridges used for trade.", null, null},
            {"QUALITY", "Calibration certificates for production and quality-control instruments", "GSA / accredited calibration providers", "Supports accurate measurement and quality control.", null, null},
            {"PRODUCTION", "Statutory inspection certificates for pressure vessels", "DFI / relevant inspection bodies", "Required examination of applicable pressure equipment.", null, null},
            {"PRODUCTION", "Boiler inspection and certification, where applicable", "DFI / relevant inspection bodies", "Confirms safety of applicable boilers.", null, null},
            {"PRODUCTION", "Lifting equipment inspection certificates", "DFI / relevant inspection bodies", "Inspection of applicable cranes, hoists and lifting equipment.", null, null},
            {"PRODUCTION", "Electrical installation inspection and certification, where applicable", "Relevant electrical regulatory authorities / licensed electrical professionals", "Confirms compliance of applicable electrical installations.", null, null},
            {"PRODUCTION", "Equipment-specific statutory approvals, where applicable", "Relevant authorities", "Covers specialised equipment subject to statutory approval.", null, null},
            {"LOGISTICS", "Import Declaration Form (IDF)", "Ministry of Trade / relevant import process", "Supports applicable import transactions.", null, null},
            {"LOGISTICS", "Customs import clearance documentation", "Ghana Revenue Authority (GRA) – Customs Division", "Required for clearing imported clinker, gypsum, machinery and other materials.", null, null},
            {"LOGISTICS", "Applicable import permits and approvals", "Relevant regulatory authorities", "Depends on the particular imported goods.", null, null},
            {"LOGISTICS", "Customs warehouse or bonded facility licence, if applicable", "GRA Customs", "Required if the company operates a facility under a bonded or customs warehouse regime.", null, null},
            {"LOGISTICS", "Vehicle registration certificates", "Driver and Vehicle Licensing Authority (DVLA)", "Registration of company-owned vehicles.", null, null},
            {"LOGISTICS", "Roadworthiness certificates", "DVLA / authorised testing stations", "Confirms that applicable vehicles are roadworthy.", null, null},
            {"LOGISTICS", "Driver's licences", "DVLA", "Confirms drivers are properly licensed.", null, null},
            {"LOGISTICS", "Commercial vehicle operating permits, where applicable", "Relevant transport / local authorities", "Requirements depend on the vehicle and type of operation.", null, null},
            {"LOGISTICS", "GPHA stevedoring licence, if the company itself provides stevedoring services", "Ghana Ports and Harbours Authority (GPHA)", "Authorisation to provide stevedoring services at the port.", null, null},
            {"LOGISTICS", "Supplier and contractor registrations or approvals, where required", "Relevant authorities", "Ensures suppliers and contractors hold applicable licences.", null, null},
            {"HR", "Employer registration", "Social Security and National Insurance Trust (SSNIT)", "Registration as an employer for social security obligations.", null, null},
            {"HR", "Occupational pension scheme registration / approved scheme documentation", "National Pensions Regulatory Authority (NPRA)", "Ensures the company's occupational pension arrangements comply with applicable requirements.", null, null},
            {"HR", "Work permits for expatriate employees, where applicable", "Ghana Immigration Service (GIS)", "Authorises eligible foreign employees to work in Ghana.", null, null},
            {"HR", "Residence permits for expatriate employees, where applicable", "GIS", "Authorises eligible expatriates to reside in Ghana.", null, null},
            {"HR", "Employment-related statutory registrations and records", "Relevant labour authorities", "Supports compliance with employment requirements.", null, null},
            {"HR", "Professional licences for regulated positions, where applicable", "Relevant professional regulators", "Confirms that employees in regulated professions hold required licences.", null, null},
            {"FINANCE", "Corporate Tax Registration / Tax Identification details", "Ghana Revenue Authority (GRA)", "Supports the company's tax obligations.", null, null},
            {"FINANCE", "VAT Registration, where applicable", "GRA", "Registration for Value Added Tax obligations.", null, null},
            {"FINANCE", "PAYE registration and compliance", "GRA", "Employer obligations relating to employee income tax deductions.", null, null},
            {"FINANCE", "Customs tax and import duty compliance", "GRA Customs", "Supports tax and duty obligations on imported goods.", null, null},
            {"FINANCE", "Tax Clearance Certificate, where required", "GRA", "Evidence of tax compliance for transactions or applications requiring it.", null, null},
            {"FINANCE", "Tax exemptions or relief approvals, where applicable", "GRA / relevant Ministry", "Applies only where the company qualifies and approval is obtained.", null, null},
            {"IT", "Data Protection Registration Certificate", "Data Protection Commission (DPC)", "Registration of the company as a data controller or processor, as applicable.", null, null},
            {"IT", "Data Protection Registration Renewal", "DPC", "Renewal of the company's registration.", null, null},
            {"IT", "Data Protection Supervisor appointment and related compliance requirements", "DPC", "Supports the company's data protection obligations.", null, null},
            {"IT", "Radio frequency or telecommunications equipment approvals, where applicable", "National Communications Authority (NCA)", "Required for relevant regulated communications equipment or activities.", null, null},
            {"IT", "Software and system licences", "Relevant software vendors", "Ensures authorised use of company software.", null, null},
            {"CORPORATE", "Certificate of Incorporation", "Office of the Registrar of Companies (ORC)", "Shows that Golden Cement is incorporated as a company and may operate as one.", "Finance / Legal", null},
            {"CORPORATE", "Company constitution and statutory corporate records", "ORC", "The company's constitution and the corporate records the law requires it to keep.", "Legal / Finance", null},
            {"CORPORATE", "Annual Returns", "ORC", "The yearly return to the Registrar of Companies that keeps the company in good standing.", "Finance / Legal", null},
            {"CORPORATE", "Beneficial Ownership registration and updates", "ORC", "Records the people who ultimately own or control the company, kept up to date with the Registrar.", "Legal / Finance", null},
            {"CORPORATE", "Business Operating Permit", "Relevant Metropolitan, Municipal or District Assembly (MMDA)", "The local assembly's permit to run the business in its area.", "Admin / Finance", null},
            {"CORPORATE", "Building Permit", "Relevant MMDA", "Approval from the local assembly for buildings and structures on the site.", "Engineering / Projects", null},
            {"CORPORATE", "Development or planning permit, where applicable", "Relevant MMDA / planning authority", "Planning approval for new developments on the site, where required.", "Engineering / Projects", null},
            {"CORPORATE", "Trademark registration for Golden Cement's logo and brand", "Registrar-General / Intellectual Property Office", "Protects the Golden Cement name and logo from being used by others.", "Branding / Legal", null},
            {"CORPORATE", "Formal documentation of the company's non-political status, as directed by Management", "Relevant authority, depending on the document or purpose", "Records the company's non-political position, as directed by Management.", "Legal / Management", null},
            {"CORPORATE", "Industry association registration or membership", "Relevant industry associations", "Membership of the industry associations the company belongs to.", "Corporate Affairs", null},
            {"CORPORATE", "Regulatory correspondence and company-wide licence records", "Various regulatory authorities", "Letters and records exchanged with regulators, kept in one place for every department.", "All departments", null},
            {"INSURANCE", "Public Liability Insurance", "The insurer", "Covers eligible third-party liability risks.", "Finance / HSE", null},
            {"INSURANCE", "Property All-Risk Insurance", "The insurer", "Protects insured company buildings, equipment and assets.", "Finance / Administration", null},
            {"INSURANCE", "Machinery Breakdown Insurance", "The insurer", "Covers insured machinery breakdown risks.", "Finance / Engineering", null},
            {"INSURANCE", "Fire and Special Perils Insurance", "The insurer", "Covers insured property against specified risks.", "Finance / HSE", null},
            {"INSURANCE", "Marine Cargo Insurance", "The insurer", "Covers insured imported cargo during transit, subject to policy terms.", "Finance / Logistics", null},
            {"INSURANCE", "Goods-in-Transit Insurance", "The insurer", "Covers eligible goods during transportation.", "Logistics / Finance", null},
            {"INSURANCE", "Motor Vehicle Insurance", "The insurer", "Covers company vehicles as required by law and policy terms.", "Logistics / Finance", null},
            {"INSURANCE", "Workmen's Compensation Insurance", "The insurer", "Provides cover for applicable occupational injury and employment risks.", "HR / HSE / Finance", null},
            {"INSURANCE", "Group Life Insurance", "The insurer", "Provides employee life insurance benefits.", "HR / Finance", null},
            {"INSURANCE", "Group Personal Accident Insurance", "The insurer", "Provides cover for eligible accidental injury or death.", "HR / HSE / Finance", null},
            {"INSURANCE", "Business Interruption Insurance", "The insurer", "Covers specified financial losses following an insured interruption.", "Finance / Engineering", null},
            {"INSURANCE", "Directors and Officers Liability Insurance", "The insurer", "Covers eligible management liability risks.", "Finance / Legal", null},
    };

    @Override
    public void migrate(Context context) throws Exception {
        try (Statement s = context.getConnection().createStatement()) {
            for (String sql : SQL) {
                s.execute(sql);
            }
        }
        try (PreparedStatement ps = context.getConnection().prepareStatement(
                "INSERT INTO compliance.licence_types (id, department, name, authority, purpose, supporting, law, position) VALUES (gen_random_uuid(), ?, ?, ?, ?, ?, ?, ?)")) {
            for (int i = 0; i < TYPES.length; i++) {
                String[] t = TYPES[i];
                for (int c = 0; c < 6; c++) {
                    ps.setString(c + 1, t[c]);
                }
                ps.setInt(7, i + 1);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }
}

"""V81 基表白名单。按父表优先排列，首列组为主键。"""

TABLES = {
    "app_roles": ("id",
        "id code name"),
    "app_permissions": ("id",
        "id code name"),
    "app_role_permissions": ("role_id permission_id",
        "role_id permission_id"),
    "app_role_delegations": ("administrator_role_id assignable_role_id",
        "administrator_role_id assignable_role_id"),
    "app_users": ("id",
        "id username password_hash enabled created_at credential_version created_by_user_id"),
    "app_user_roles": ("user_id role_id",
        "user_id role_id"),
    "app_user_permissions": ("user_id permission_id",
        "user_id permission_id"),
    "manyibao_accounts": ("id",
        "id owner_id username password_ciphertext remark created_at updated_at province_code "
        "city_code"),
    "catalog_products": ("code",
        "code name status"),
    "catalog_materials": ("code",
        "code name standard_unit unit_price unit_price_date unit_price_observed_at"),
    "catalog_recipe_lines": ("id",
        "id product_code material_code quantity"),
    "catalog_delivery_options": ("id",
        "material_code delivery_code delivery_name specification delivery_unit conversion_factor "
        "conversion_unit id"),
    "catalog_delivery_suppliers": ("delivery_code",
        "delivery_code material_name supplier_name contact_phone storage_condition"),
    "catalog_delivery_supplier_aliases": ("manyibao_material_id",
        "manyibao_material_id delivery_code"),
    "catalog_supplier_materials": ("manyibao_material_id",
        "manyibao_material_id material_name supplier_name contact_phone storage_condition"),
    "catalog_pending_items": ("id",
        "id target_table record_key data missing_fields created_at updated_at action base_version "
        "source_json"),
    "catalog_material_match_confirmations": ("id",
        "id pending_id actor_id confirmed_at delivery_code delivery_name specification "
        "delivery_unit material_code material_name standard_unit conversion_factor conversion_unit "
        "basis"),
    "inventory_documents": ("id",
        "id owner_id account_id remote_id store_id store_name org_code busi_date bill_no status "
        "fetched_at detail_fetched_at raw_detail_json raw_list_json"),
    "inventory_ledgers": ("id",
        "id owner_id account_id document_id inputs_json version created_at updated_at name "
        "raw_source_json source_store_id source_remote_id source_store_name inventory_date "
        "remarks_json notice_read_at"),
    "sales_records": ("id",
        "id owner_id account_id start_date end_date fetched_at line_count raw_response_json name "
        "version"),
    "demand_documents": ("account_id remote_id",
        "owner_id account_id remote_id store_id store_name bill_no up_bill_no deliver_date "
        "supplier_id supplier_name bill_type detail_fetched_at listed_at raw_detail_json "
        "raw_list_json"),
    "demand_records": ("id",
        "id owner_id account_id saved_at start_date end_date order_count line_count snapshot name "
        "version"),
    "scrap_documents": ("account_id remote_id",
        "owner_id account_id remote_id store_id bill_no bill_date raw_detail_json "
        "detail_fetched_at listed_at store_name status reason amount"),
    "scrap_catalogs": ("account_id",
        "owner_id account_id raw_response_json fetched_at"),
    "scrap_records": ("id",
        "id owner_id account_id name version saved_at start_date end_date order_count line_count "
        "snapshot"),
    "marinade_sales_records": ("id",
        "id owner_id account_id start_date end_date saved_at line_count daily_sales_json name "
        "version"),
    "work_hours_records": ("id",
        "id owner_id name version source_filename source_file start_date end_date record_count "
        "employee_count total_hours night_hours triple_hours subsidy_days anomaly_count "
        "calculation_json created_at updated_at hourly_rates hourly_rates_version subsidy_standard"),
    "staff_schedules": ("id",
        "id owner_id name version start_date end_date status employee_count assigned_days "
        "planned_minutes content_json created_at updated_at"),
    "background_tasks": ("id",
        "id owner_id account_id kind request status created_at lease_until finished_at read_at "
        "result error_status error_code error_message result_ref ledger_id execution_token "
        "recovered"),
    "ai_settings": ("id",
        "id daily_limit user_concurrency instance_concurrency max_tokens reset_minute version"),
    "ai_daily_calls": ("owner_id usage_day",
        "owner_id usage_day calls"),
    "ai_call_usage": ("id",
        "id owner_id account_id model usage_day started_at input_tokens output_tokens duration_ms "
        "outcome"),
    "ai_conversations": ("id",
        "id owner_id account_id module ledger_id marinade_id record_version facts updated_at "
        "sales_id scrap_id demand_id"),
    "ai_messages": ("id",
        "id conversation_id question answer status created_at"),
    "ai_operating_alerts": ("id",
        "id owner_id account_id module item_key state first_day last_day direction evidence "
        "version"),
    "ai_store_documents": ("id",
        "id owner_id account_id title source content expires_on version updated_at"),
    "ai_business_actions": ("id",
        "id owner_id account_id username account_updated_at module operation target_id "
        "target_version period before_value after_value state created_at expires_at decided_at"),
}

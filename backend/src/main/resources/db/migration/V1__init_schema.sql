-- SentinelAI initial schema (PostgreSQL 16)

CREATE TABLE departments (
    id UUID PRIMARY KEY,
    name VARCHAR(100) NOT NULL UNIQUE,
    monthly_budget NUMERIC(14, 6) NOT NULL CHECK (monthly_budget >= 0),
    current_spend NUMERIC(14, 6) NOT NULL DEFAULT 0 CHECK (current_spend >= 0),
    alert_threshold_pct SMALLINT NOT NULL DEFAULT 80 CHECK (alert_threshold_pct BETWEEN 1 AND 100),
    rpm_limit INT NOT NULL DEFAULT 60 CHECK (rpm_limit > 0),
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE api_keys (
    id UUID PRIMARY KEY,
    department_id UUID NOT NULL REFERENCES departments(id) ON DELETE CASCADE,
    key_hash VARCHAR(64) NOT NULL UNIQUE CHECK (char_length(key_hash) = 64),
    key_prefix VARCHAR(16) NOT NULL,
    label VARCHAR(100),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    revoked_at TIMESTAMPTZ
);

CREATE INDEX idx_api_keys_department_id ON api_keys (department_id);

CREATE TABLE ai_models (
    id UUID PRIMARY KEY,
    model_code VARCHAR(100) NOT NULL UNIQUE,
    provider VARCHAR(50) NOT NULL,
    input_cost_per_1m_tokens NUMERIC(14, 6) NOT NULL CHECK (input_cost_per_1m_tokens >= 0),
    output_cost_per_1m_tokens NUMERIC(14, 6) NOT NULL CHECK (output_cost_per_1m_tokens >= 0),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE usage_receipts (
    id UUID PRIMARY KEY,
    department_id UUID NOT NULL REFERENCES departments(id) ON DELETE RESTRICT,
    api_key_id UUID NOT NULL REFERENCES api_keys(id) ON DELETE RESTRICT,
    ai_model_id UUID NOT NULL REFERENCES ai_models(id) ON DELETE RESTRICT,
    masked_prompt TEXT NOT NULL,
    prompt_tokens INT NOT NULL CHECK (prompt_tokens >= 0),
    completion_tokens INT NOT NULL CHECK (completion_tokens >= 0),
    total_cost NUMERIC(14, 6) NOT NULL CHECK (total_cost >= 0),
    redacted_entities_summary JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_usage_receipts_dept_created_at ON usage_receipts (department_id, created_at DESC);

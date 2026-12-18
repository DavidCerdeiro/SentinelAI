-- Baseline AI model catalogue with per-1M-token tariffs (PostgreSQL 16)
-- Idempotent: existing model codes are left untouched.

INSERT INTO ai_models (
    id,
    model_code,
    provider,
    input_cost_per_1m_tokens,
    output_cost_per_1m_tokens,
    active
) VALUES
    (
        '00000000-0000-4000-8000-000000000001',
        'sentinel-mock',
        'sentinel-local',
        0.500000,
        1.500000,
        TRUE
    ),
    (
        '00000000-0000-4000-8000-000000000002',
        'gpt-4o-mini',
        'openai',
        0.150000,
        0.600000,
        TRUE
    ),
    (
        '00000000-0000-4000-8000-000000000003',
        'gpt-4o',
        'openai',
        2.500000,
        10.000000,
        TRUE
    )
ON CONFLICT (model_code) DO NOTHING;

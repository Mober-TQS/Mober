-- APENAS para uma base de dados local de demonstração e com hub/bicycle vazios.
-- Primeiro arranca o backend para criar as tabelas; este ficheiro não é carregado automaticamente.
BEGIN;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM hub) OR EXISTS (SELECT 1 FROM bicycle) THEN
        RAISE EXCEPTION 'A demonstração exige tabelas hub e bicycle vazias';
    END IF;
END $$;

INSERT INTO hub (identifier, name, name_key, latitude, longitude, capacity, active) VALUES
    ('demo-forum', 'Demo — Fórum Aveiro', 'demo — fórum aveiro', 40.6413, -8.6535, 12, true),
    ('demo-universidade', 'Demo — Universidade de Aveiro', 'demo — universidade de aveiro', 40.6306, -8.6585, 10, true),
    ('demo-vazio', 'Demo — Posto vazio', 'demo — posto vazio', 40.6270, -8.6490, 5, true),
    ('demo-inativo', 'Demo — Posto inativo', 'demo — posto inativo', 40.6400, -8.6400, 5, false);

INSERT INTO bicycle (fleet_id, current_hub_id, status, battery_percent, fault_blocked)
SELECT sample.fleet_id, hub.id, sample.state, sample.battery, sample.blocked
FROM (VALUES
    ('DEMO-001', 'Demo — Fórum Aveiro', 'DISPONIVEL', 75.00, false),
    ('DEMO-002', 'Demo — Fórum Aveiro', 'DISPONIVEL', 74.00, false),
    ('DEMO-003', 'Demo — Universidade de Aveiro', 'DISPONIVEL', 90.00, false),
    ('DEMO-004', 'Demo — Universidade de Aveiro', 'RESERVADA', 100.00, false),
    ('DEMO-005', 'Demo — Posto inativo', 'DISPONIVEL', 100.00, false)
) AS sample(fleet_id, hub_name, state, battery, blocked)
JOIN hub hub ON hub.name = sample.hub_name;

COMMIT;

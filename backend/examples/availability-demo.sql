-- APENAS para uma base de dados local de demonstração e com hubs/bikes vazios.
-- Primeiro arranca o backend para criar as tabelas; este ficheiro não é carregado automaticamente.
BEGIN;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM hubs) OR EXISTS (SELECT 1 FROM bikes) THEN
        RAISE EXCEPTION 'A demonstração exige tabelas hubs e bikes vazias';
    END IF;
END $$;

INSERT INTO hubs (nome, latitude, longitude, capacidade, ativo) VALUES
    ('Demo — Fórum Aveiro', 40.6413, -8.6535, 12, true),
    ('Demo — Universidade de Aveiro', 40.6306, -8.6585, 10, true),
    ('Demo — Posto vazio', 40.6270, -8.6490, 5, true),
    ('Demo — Posto inativo', 40.6400, -8.6400, 5, false);

INSERT INTO bikes (identificador_frota, hub_atual_id, estado_operacional, nivel_bateria, impedida_avaria)
SELECT sample.fleet_id, hub.id, sample.state, sample.battery, sample.blocked
FROM (VALUES
    ('DEMO-001', 'Demo — Fórum Aveiro', 'DISPONIVEL', 75.00, false),
    ('DEMO-002', 'Demo — Fórum Aveiro', 'DISPONIVEL', 74.00, false),
    ('DEMO-003', 'Demo — Universidade de Aveiro', 'DISPONIVEL', 90.00, false),
    ('DEMO-004', 'Demo — Universidade de Aveiro', 'RESERVADA', 100.00, false),
    ('DEMO-005', 'Demo — Posto inativo', 'DISPONIVEL', 100.00, false)
) AS sample(fleet_id, hub_name, state, battery, blocked)
JOIN hubs hub ON hub.nome = sample.hub_name;

COMMIT;

DO $$
DECLARE
    legacy_usage regclass := to_regclass('fleet_usage');
    current_usage regclass := to_regclass('usage');
    period_table regclass := to_regclass('usage_period');
    usage_column smallint;
    legacy_fk record;
    needs_migration boolean;
    usage_sequence regclass;
BEGIN
    -- Aceita REVISAO_MANUAL também em esquemas criados antes deste estado.
    ALTER TABLE pickup_attempt
        DROP CONSTRAINT IF EXISTS pickup_attempt_status_check,
        ADD CONSTRAINT pickup_attempt_status_check CHECK (status IN (
            'PREPARADA', 'CAUCAO_AUTORIZADA', 'DESBLOQUEIO_PENDENTE',
            'RECONCILIACAO_PENDENTE', 'REVISAO_MANUAL', 'RECUSA_CONFIRMADA',
            'DESBLOQUEIO_CONFIRMADO', 'CONCLUIDA', 'RECUSADA'));

    -- Aceita CAPTURED (caução capturada, SCRUM-112) em esquemas criados antes deste estado.
    ALTER TABLE IF EXISTS deposit_authorization
        DROP CONSTRAINT IF EXISTS deposit_authorization_status_check,
        ADD CONSTRAINT deposit_authorization_status_check CHECK (status IN (
            'AUTHORIZED', 'RELEASED', 'CAPTURED'));

    -- O ddl-auto=update tenta ADD COLUMN ... NOT NULL sem valor por omissão, o que falha com períodos já
    -- existentes. Os períodos anteriores ficam com distância 0: não há posições GPS guardadas para a calcular.
    ALTER TABLE usage_period ADD COLUMN IF NOT EXISTS distance_km numeric(10,4) NOT NULL DEFAULT 0;

    -- Preço aceite na reserva (SCRUM-121). As reservas anteriores ficam com 0,07, o valor em vigor na altura.
    ALTER TABLE IF EXISTS reservation ADD COLUMN IF NOT EXISTS price_per_km numeric(11,3) NOT NULL DEFAULT 0.07;

    -- Valores aceites no pedido de levantamento. As tentativas anteriores ficam com os que estavam em vigor.
    ALTER TABLE pickup_attempt
        ADD COLUMN IF NOT EXISTS price_per_km numeric(11,3) NOT NULL DEFAULT 0.07,
        ADD COLUMN IF NOT EXISTS deposit_amount numeric(10,2) NOT NULL DEFAULT 10.00;

    -- Tentativas com reserva que o código anterior deixou por autorizar: ficam com a caução e o preço da
    -- reserva, para não ser autorizada uma segunda caução. Só corre se existirem todas as colunas usadas.
    IF (SELECT count(*) FROM pg_attribute WHERE NOT attisdropped AND (
            (attrelid = to_regclass('pickup_attempt')
                AND attname IN ('user_id', 'bicycle_id', 'deposit_operation_key'))
            OR (attrelid = to_regclass('reservation')
                AND attname IN ('status', 'user_id', 'bicycle_id', 'deposit_operation_key'))
            OR (attrelid = to_regclass('deposit_authorization')
                AND attname IN ('operation_key', 'amount')))) = 9 THEN
        UPDATE pickup_attempt a SET deposit_operation_key = r.deposit_operation_key,
               deposit_amount = d.amount, price_per_km = r.price_per_km
          FROM reservation r JOIN deposit_authorization d ON d.operation_key = r.deposit_operation_key
         WHERE a.status = 'PREPARADA' AND a.deposit_operation_key IS NULL
           AND r.status = 'ATIVA' AND r.user_id = a.user_id AND r.bicycle_id = a.bicycle_id;
    END IF;

    -- O preço passa a ter 3 casas: o Hibernate não alarga a coluna e 0,001 seria gravado como 0,00 sem erro.
    -- As viagens sem preço ficam com 0,07, o valor em vigor na altura.
    IF EXISTS (SELECT 1 FROM pg_attribute
               WHERE attrelid = current_usage AND attname = 'price_per_km' AND NOT attisdropped) THEN
        IF (SELECT format_type(atttypid, atttypmod) FROM pg_attribute
            WHERE attrelid = current_usage AND attname = 'price_per_km') <> 'numeric(11,3)' THEN
            ALTER TABLE usage ALTER COLUMN price_per_km TYPE numeric(11,3);
        END IF;
        UPDATE usage SET price_per_km = 0.07 WHERE price_per_km IS NULL;
    END IF;

    IF legacy_usage IS NULL THEN
        RETURN;
    END IF;

    SELECT attnum INTO usage_column FROM pg_attribute
    WHERE attrelid = period_table AND attname = 'usage_id' AND NOT attisdropped;

    LOCK TABLE usage_period IN ACCESS EXCLUSIVE MODE;
    SELECT EXISTS (
        SELECT 1 FROM pg_constraint WHERE contype = 'f' AND conrelid = period_table
          AND confrelid = legacy_usage AND conkey = ARRAY[usage_column]
    ) INTO needs_migration;

    IF NOT needs_migration THEN
        RETURN;
    END IF;

    LOCK TABLE usage IN ACCESS EXCLUSIVE MODE;
    LOCK TABLE fleet_usage IN SHARE MODE;

    -- IDs sobrepostos são ambíguos. Falha antes de mover dados ou remover a FK.
    IF EXISTS (SELECT 1 FROM fleet_usage legacy JOIN usage current_row ON current_row.id = legacy.id) THEN
        RAISE EXCEPTION 'A migração de fleet_usage exige reconciliar IDs de utilização sobrepostos';
    END IF;

    IF EXISTS (SELECT 1 FROM fleet_usage) THEN
        INSERT INTO usage (id, user_id, status, started_at, return_due_at, ended_at, active_user_id,
                           price_per_km, late_fee_per_hour)
        SELECT id, user_id, status, started_at, return_due_at, ended_at, active_user_id,
               coalesce((to_jsonb(legacy)->>'price_per_km')::numeric, 0.07), (to_jsonb(legacy)->>'late_fee_per_hour')::numeric
        FROM fleet_usage legacy;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE contype = 'f' AND conrelid = period_table
          AND confrelid = current_usage AND conkey = ARRAY[usage_column] AND convalidated
    ) THEN
        ALTER TABLE usage_period ADD CONSTRAINT usage_period_usage_current_fk
            FOREIGN KEY (usage_id) REFERENCES usage(id);
    END IF;

    FOR legacy_fk IN
        SELECT conname FROM pg_constraint WHERE contype = 'f' AND conrelid = period_table
          AND confrelid = legacy_usage AND conkey = ARRAY[usage_column]
    LOOP
        EXECUTE format('ALTER TABLE usage_period DROP CONSTRAINT %I', legacy_fk.conname);
    END LOOP;

    usage_sequence := pg_get_serial_sequence('usage', 'id');
    IF EXISTS (SELECT 1 FROM usage) THEN
        PERFORM setval(usage_sequence, greatest(pg_sequence_last_value(usage_sequence), (SELECT max(id) FROM usage)));
    END IF;
END
$$;

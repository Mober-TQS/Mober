package pt.ua.tqs.mober.fleet;

import org.springframework.data.repository.CrudRepository;

interface TelemetryReceiptRepository extends CrudRepository<TelemetryReceipt, TelemetryReceipt.Key> {}

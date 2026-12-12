package pt.ua.tqs.mober.fleet;

/** Uma chave de idempotência não pode identificar pedidos diferentes. */
class PickupKeyConflict extends IllegalArgumentException {
    PickupKeyConflict() { super("A referência pertence a outro pedido."); }
}

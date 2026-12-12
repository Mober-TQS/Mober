package pt.ua.tqs.mober.fleet;

/** A bicicleta indicada não existe no inventário. */
class PickupBicycleNotFound extends IllegalArgumentException {
    PickupBicycleNotFound() { super("Bicicleta inexistente."); }
}

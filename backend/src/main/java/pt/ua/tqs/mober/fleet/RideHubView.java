package pt.ua.tqs.mober.fleet;

import io.swagger.v3.oas.annotations.media.Schema;

/** O hub de uma viagem tal como a API o mostra: identificador e nome. */
@Schema(description = "Hub de uma viagem")
record RideHubView(
        @Schema(description = "Identificador do hub") String identifier,
        @Schema(description = "Nome do hub") String name) { }

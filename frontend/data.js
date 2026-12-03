export const demoHubs = [
  {
    id: 1,
    name: "Universidade de Aveiro",
    latitude: 40.6312,
    longitude: -8.6596,
    bikes: [
      { id: 101, battery: 95 },
      { id: 102, battery: 82 },
      { id: 103, battery: 76 },
    ],
  },
  {
    id: 2,
    name: "Fórum Aveiro",
    latitude: 40.6403,
    longitude: -8.6511,
    bikes: [
      { id: 201, battery: 90 },
      { id: 202, battery: 79 },
    ],
  },
  {
    id: 3,
    name: "Estação de Aveiro",
    latitude: 40.6435,
    longitude: -8.6389,
    bikes: [{ id: 301, battery: 88 }],
  },
  {
    id: 4,
    name: "Glicínias",
    latitude: 40.6272,
    longitude: -8.6471,
    bikes: [],
  },
];

export function distanceKm(a, b, c, d) {
  const rad = Math.PI / 180,
    x = Math.sin(((c - a) * rad) / 2),
    y = Math.sin(((d - b) * rad) / 2);
  const v = x * x + Math.cos(a * rad) * Math.cos(c * rad) * y * y;
  return 12742.0176 * Math.atan2(Math.sqrt(v), Math.sqrt(Math.max(0, 1 - v)));
}

export function demoAvailability(location) {
  return demoHubs
    .map((hub) => ({
      ...hub,
      availableCount: hub.bikes.length,
      distanceKm: location
        ? distanceKm(
            location.latitude,
            location.longitude,
            hub.latitude,
            hub.longitude,
          )
        : null,
    }))
    .sort((a, b) =>
      location ? a.distanceKm - b.distanceKm || a.id - b.id : 0,
    );
}

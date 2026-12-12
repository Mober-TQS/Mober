/** Pede localização apenas quando invocado pelo utilizador. */

export function requestLocation(geolocation) {
  if (!geolocation)
    return Promise.resolve({ coords: null, reason: "unsupported" });
  return new Promise((resolve) => {
    try {
      geolocation.getCurrentPosition(
        ({ coords }) => {
          const { latitude, longitude } = coords;
          if (
            !Number.isFinite(latitude) ||
            !Number.isFinite(longitude) ||
            Math.abs(latitude) > 90 ||
            Math.abs(longitude) > 180
          ) {
            resolve({ coords: null, reason: "unavailable" });
          } else {
            resolve({ coords: { latitude, longitude }, reason: null });
          }
        },
        (error) =>
          resolve({
            coords: null,
            reason:
              error.code === 1
                ? "denied"
                : error.code === 3
                  ? "timeout"
                  : "unavailable",
          }),
        { timeout: 10000, maximumAge: 60000 },
      );
    } catch {
      resolve({ coords: null, reason: "unavailable" });
    }
  });
}

export function availabilityUrl(coords, replacements = false) {
  const path = replacements ? "/api/hubs/availability/replacements" : "/api/hubs/availability";
  return coords
    ? `${path}?${new URLSearchParams(coords)}`
    : path;
}

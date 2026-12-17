package pt.ua.deti.tqs.p11.simulator.command;

/** One replacement, including retries of the same command. */
public record BatteryReplacement(double percent, long version) {
  public BatteryReplacement {
    if (!Double.isFinite(percent) || percent < 0 || percent > 100 || version < 1) {
      throw new IllegalArgumentException("Invalid battery replacement");
    }
  }
}

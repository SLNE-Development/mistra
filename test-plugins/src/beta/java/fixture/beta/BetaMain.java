package fixture.beta;

public final class BetaMain {
    /** Beta DECLARES a dependency on Alpha, so this must resolve. */
    public static String callAlpha() { return fixture.alpha.AlphaApi.greet(); }
}

package fixture.gamma;

public final class GammaMain {
    /** Gamma declares NO dependency on Alpha, so this must fail. */
    public static Class<?> loadAlpha() throws ClassNotFoundException {
        return Class.forName("fixture.alpha.AlphaApi", true, GammaMain.class.getClassLoader());
    }
}

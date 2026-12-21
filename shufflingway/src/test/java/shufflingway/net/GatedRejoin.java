package shufflingway.net;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A test's hold on a connection's way back: while {@code shut} is set, every try at reconnecting
 * fails, so that the two sides stay apart as if the network were down. A goodbye still goes
 * through ({@link GameConnection.Rejoin#farewell}).
 */
public final class GatedRejoin implements GameConnection.Rejoin {

    private final GameConnection.Rejoin way;
    private final AtomicBoolean shut;

    public GatedRejoin(GameConnection.Rejoin way, AtomicBoolean shut) {
        this.way = way;
        this.shut = shut;
    }

    @Override
    public GameConnection.Link reconnect() throws IOException {
        if (shut.get()) throw new IOException("held apart by the test");
        return way.reconnect();
    }

    @Override
    public boolean direct() {
        return way.direct();
    }

    @Override
    public void stop() {
        way.stop();
    }

    @Override
    public void farewell(GameAction goodbye, long timeoutMs) throws IOException {
        way.farewell(goodbye, timeoutMs);
    }
}

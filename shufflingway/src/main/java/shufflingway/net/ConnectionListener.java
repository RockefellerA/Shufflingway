package shufflingway.net;

public interface ConnectionListener {
    void onActionReceived(GameAction action);

    /**
     * The connection ended without this side closing it: the far side left or hung up, the network
     * failed, or the far side went silent past its heartbeat. Called once, on a background thread.
     * On a connection that rejoins ({@link GameConnection#enableRejoin}), only once rejoining has
     * failed or been refused: the game is over.
     */
    void onDisconnected(String reason);

    /**
     * A connection that rejoins has dropped, and is waiting to be whole again. What the game sends
     * meanwhile is kept, and delivered once it is. Called on a background thread.
     *
     * @param ourEnd whether this side's own link failed, and it is dialing again; otherwise the
     *               server said the far side's did, and is holding the game for them
     * @param reason what failed, for a log
     */
    default void onInterrupted(boolean ourEnd, String reason) {}

    /** Both sides are connected again after {@link #onInterrupted}. Called on a background thread. */
    default void onResumed() {}
}

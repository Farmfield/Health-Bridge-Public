package se.farmfield.healthbridge;

/** Recover only the transport. Never replay a meal or write health records. */
final class ReceiverRecovery {
    interface Receiver {
        boolean responds();
        void restart() throws Exception;
    }
    static boolean check(Receiver receiver) {
        if (receiver.responds()) return true;
        try { receiver.restart(); }
        catch (Exception error) { return false; }
        return receiver.responds();
    }
}

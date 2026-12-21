package agabridge.protocol;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Local transfer IDs and the receiver's save result, scoped to the current connection. */
public final class FileReceipts {
    public enum Result { SAVED, REJECTED, UNCONFIRMED, SEND_FAILED }

    private final Map<String, CompletableFuture<Result>> pending = new ConcurrentHashMap<>();

    public CompletableFuture<Result> track(String id) {
        CompletableFuture<Result> receipt = new CompletableFuture<>();
        pending.put(id, receipt);
        return receipt;
    }

    public void receive(String payload) {
        int split = payload.indexOf('|');
        if (split <= 0) return;
        String status = payload.substring(split + 1);
        Result result;
        if ("OK".equals(status)) result = Result.SAVED;
        else if ("ERROR".equals(status)) result = Result.REJECTED;
        else return;
        CompletableFuture<Result> receipt = pending.get(payload.substring(0, split));
        if (receipt != null) receipt.complete(result);
    }

    public static String payload(String id, boolean saved) {
        return id + (saved ? "|OK" : "|ERROR");
    }

    public Result await(CompletableFuture<Result> receipt) {
        return await(receipt, 8, TimeUnit.SECONDS);
    }

    Result await(CompletableFuture<Result> receipt, long timeout, TimeUnit unit) {
        try {
            return receipt.get(timeout, unit);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return Result.UNCONFIRMED;
        } catch (ExecutionException | TimeoutException ex) {
            return Result.UNCONFIRMED;
        }
    }

    public void forget(String id, CompletableFuture<Result> receipt) {
        pending.remove(id, receipt);
    }

    public void connectionClosed() {
        pending.forEach((id, receipt) -> {
            if (pending.remove(id, receipt)) receipt.complete(Result.UNCONFIRMED);
        });
    }
}

package guru.interlis.csv;

import guru.interlis.execution.CancellationToken;
import guru.interlis.source.SourceId;
import guru.interlis.transfer.*;
import guru.interlis.transfer.TransferEvent.*;
import java.io.*;
import java.util.*;

/**
 * Streaming CSV adapter for one FULL basket. Owns its input and closes it on
 * failure or close. A supplied plan must match the exact header. Instances are single-caller.
 */
public final class CsvReader extends TransferReader {
    private final CsvReadOptions options;
    private final CsvRecords rows;
    private final Optional<SourceId> source;
    private final TransferIdentity.BasketId basket = new TransferIdentity.BasketId("csv", TransferIdentity.IdOrigin.SYNTHETIC);
    private CsvReadPlan plan;
    private long count;
    private boolean closed;
    private enum State { START, BASKET, ROWS, END, DONE }
    private State state = State.START;

    public CsvReader(TransferPlan transfer, InputStream input, CsvReadOptions options) {
        this(transfer, input, options, Optional.empty());
    }
    public CsvReader(TransferPlan transfer, InputStream input, CsvReadOptions options, Optional<SourceId> source) {
        this(transfer, new InputStreamReader(input, options.charset().newDecoder()), options, source);
    }
    public CsvReader(TransferPlan transfer, Reader input, CsvReadOptions options, Optional<SourceId> source) {
        super(transfer, true);
        this.options = Objects.requireNonNull(options);
        this.source = Objects.requireNonNull(source);
        rows = new CsvRecords(Objects.requireNonNull(input), options);
    }
    public CsvReader(CsvReadPlan plan, InputStream input, Optional<SourceId> source) {
        this(plan.transferPlan(), input, plan.options(), source);
        this.plan = plan;
    }
    /** Available after the header has been read or when passed at construction. */
    public Optional<CsvReadPlan> readPlan() { return Optional.ofNullable(plan); }

    @Override protected Optional<TransferEvent> readEvent(CancellationToken token) {
        return switch (state) {
            case START -> {
                if (options.header() && !rows.next(null, token)) throw CsvException.config("Missing CSV header");
                var names = options.header() ? rows.fields : options.columns();
                if (plan == null) plan = new CsvReadPlan(transferPlan(), options, names);
                else if (!plan.header().equals(names)) throw CsvException.config("CSV header changed");
                var model = transferPlan().model(plan.target.model()).orElseThrow();
                state = State.BASKET;
                yield Optional.of(new StartTransfer(source, Optional.empty(), Optional.empty(),
                        List.of(new ModelDeclaration(model.symbol(), model.languageVersion(), Optional.empty(), Optional.empty()))));
            }
            case BASKET -> {
                state = State.ROWS;
                yield Optional.of(new StartBasket(basket, plan.target.topic().orElseThrow(), List.of(), BasketKind.FULL,
                        Consistency.COMPLETE, Optional.empty(), Optional.empty(), Optional.empty(), List.of()));
            }
            case ROWS -> {
                if (!plan.next(rows, token)) {
                    state = State.END;
                    yield Optional.of(new EndBasket(basket));
                }
                if (++count > options.limits().records())
                    throw new CsvException(CsvException.Reason.LIMIT, "Too many records", rows.start, 1, null);
                var identity = new TransferIdentity(basket, Optional.empty(), Optional.of(plan.id(rows, count)),
                        Optional.empty(), source);
                yield Optional.of(new ObjectEvent(new TransferObject(identity, plan.decode(rows)),
                        Optional.empty(), Consistency.COMPLETE));
            }
            case END -> {
                state = State.DONE;
                yield Optional.of(new EndTransfer());
            }
            case DONE -> Optional.empty();
        };
    }

    @Override protected void onFailure() { release(); }
    @Override protected void release() {
        if (!closed) { closed = true; rows.close(); }
    }
}

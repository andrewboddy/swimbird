package com.swimbird.fx.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.swimbird.fx.model.InstrumentMetadata;
import com.swimbird.fx.model.PriceRecord;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.DoubleBuffer;
import java.nio.IntBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Central data store. Price series are held as memory-mapped binary files:
 *   {symbol}.days   — epoch-day integers  (4 bytes/record, IntBuffer)
 *   {symbol}.closes — close prices        (8 bytes/record, DoubleBuffer)
 *
 * The OS loads only the pages actually touched, so a dataset larger than available
 * RAM works transparently. Binary files are generated from CSVs on first startup;
 * subsequent startups map the existing files directly with no CSV parsing.
 *
 * All binary search and range logic is unchanged from the heap-array version —
 * IntBuffer and DoubleBuffer support the same index-based access as int[] and double[].
 */
@Service
public class PriceStore {

    private static final Logger log = LoggerFactory.getLogger(PriceStore.class);

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    @Value("${data.snapshot.path}")
    private String snapshotPath;

    @Value("${data.binary.path}")
    private String binaryPath;

    private volatile Map<String, IntBuffer>    epochDays = Map.of();
    private volatile Map<String, DoubleBuffer> closes    = Map.of();
    private volatile Map<String, InstrumentMetadata> metadata = Map.of();

    private final ReadWriteLock lock = new ReentrantReadWriteLock();

    @PostConstruct
    public void load() {
        reload();
    }

    public void reload() {
        lock.writeLock().lock();
        try {
            doLoad(Path.of(snapshotPath), Path.of(binaryPath));
        } finally {
            lock.writeLock().unlock();
        }
    }

    private void doLoad(Path snapshotRoot, Path binaryRoot) {
        try {
            Files.createDirectories(binaryRoot);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot create binary store at " + binaryRoot, e);
        }

        Path metaPath = snapshotRoot.resolve("metadata.json");
        List<InstrumentMetadata> meta;
        try {
            meta = MAPPER.readValue(metaPath.toFile(), new TypeReference<>() {});
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read " + metaPath, e);
        }

        Map<String, InstrumentMetadata> newMeta   = new HashMap<>(meta.size() * 2);
        Map<String, IntBuffer>          newDays   = new HashMap<>(meta.size() * 2);
        Map<String, DoubleBuffer>       newCloses = new HashMap<>(meta.size() * 2);

        for (InstrumentMetadata m : meta) {
            newMeta.put(m.symbol(), m);

            Path daysFile   = binaryRoot.resolve(m.symbol() + ".days");
            Path closesFile = binaryRoot.resolve(m.symbol() + ".closes");

            if (!Files.exists(daysFile) || !Files.exists(closesFile)) {
                Path csvFile = snapshotRoot.resolve("instruments").resolve(m.symbol() + ".csv");
                if (!Files.exists(csvFile)) {
                    log.warn("No CSV found for {}, skipping", m.symbol());
                    continue;
                }
                writeBinary(csvFile, daysFile, closesFile, m.rows());
            }

            try {
                newDays.put(m.symbol(),   mapIntBuffer(daysFile));
                newCloses.put(m.symbol(), mapDoubleBuffer(closesFile));
            } catch (IOException e) {
                throw new UncheckedIOException("Failed to map binary files for " + m.symbol(), e);
            }
        }

        this.metadata  = Collections.unmodifiableMap(newMeta);
        this.epochDays = Collections.unmodifiableMap(newDays);
        this.closes    = Collections.unmodifiableMap(newCloses);

        log.info("Loaded {} instruments ({} with price data) — binary store: {}",
                newMeta.size(), newDays.size(), binaryRoot.toAbsolutePath());
    }

    /**
     * Reads a CSV and writes two binary files: one packed int[] of epoch days,
     * one packed double[] of closes. This is a one-time conversion per instrument.
     */
    private void writeBinary(Path csvFile, Path daysFile, Path closesFile, int expectedRows) {
        try (BufferedReader reader = Files.newBufferedReader(csvFile)) {
            reader.readLine(); // skip header

            int[]    days   = new int[expectedRows];
            double[] prices = new double[expectedRows];
            int count = 0;

            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) continue;

                // CSV columns: date,open,high,low,close,adj_close,volume
                int c0 = line.indexOf(',');
                int c1 = line.indexOf(',', c0 + 1);
                int c2 = line.indexOf(',', c1 + 1);
                int c3 = line.indexOf(',', c2 + 1);
                int c4 = line.indexOf(',', c3 + 1);

                days[count]   = (int) LocalDate.parse(line.substring(0, c0)).toEpochDay();
                prices[count] = Double.parseDouble(line.substring(c3 + 1, c4));
                count++;
            }

            // Write epoch-day integers: 4 bytes each, native byte order for CPU efficiency.
            try (FileChannel fc = FileChannel.open(daysFile,
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
                ByteBuffer buf = ByteBuffer.allocate(count * Integer.BYTES).order(ByteOrder.nativeOrder());
                for (int i = 0; i < count; i++) buf.putInt(days[i]);
                buf.flip();
                fc.write(buf);
            }

            // Write close prices: 8 bytes each, same byte order.
            try (FileChannel fc = FileChannel.open(closesFile,
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
                ByteBuffer buf = ByteBuffer.allocate(count * Double.BYTES).order(ByteOrder.nativeOrder());
                for (int i = 0; i < count; i++) buf.putDouble(prices[i]);
                buf.flip();
                fc.write(buf);
            }

            log.debug("Wrote binary files for {} ({} rows)", csvFile.getFileName(), count);

        } catch (IOException e) {
            throw new UncheckedIOException("Failed to convert " + csvFile + " to binary", e);
        }
    }

    /**
     * Maps a binary file of packed ints into an IntBuffer.
     * The file channel is closed immediately — the mapping survives independently.
     */
    private static IntBuffer mapIntBuffer(Path file) throws IOException {
        try (FileChannel fc = FileChannel.open(file, StandardOpenOption.READ)) {
            return fc.map(FileChannel.MapMode.READ_ONLY, 0, fc.size())
                     .order(ByteOrder.nativeOrder())
                     .asIntBuffer();
        }
    }

    /**
     * Maps a binary file of packed doubles into a DoubleBuffer.
     * The file channel is closed immediately — the mapping survives independently.
     */
    private static DoubleBuffer mapDoubleBuffer(Path file) throws IOException {
        try (FileChannel fc = FileChannel.open(file, StandardOpenOption.READ)) {
            return fc.map(FileChannel.MapMode.READ_ONLY, 0, fc.size())
                     .order(ByteOrder.nativeOrder())
                     .asDoubleBuffer();
        }
    }

    // --- public query methods ---

    public Optional<PriceRecord> getAsOf(String instrument, LocalDate date) {
        lock.readLock().lock();
        try {
            IntBuffer days = epochDays.get(instrument);
            if (days == null) return Optional.empty();

            int idx = floorIndex(days, (int) date.toEpochDay());
            if (idx < 0) return Optional.empty();

            return Optional.of(new PriceRecord(
                    LocalDate.ofEpochDay(days.get(idx)),
                    closes.get(instrument).get(idx)));
        } finally {
            lock.readLock().unlock();
        }
    }

    public List<PriceRecord> getRange(String instrument, LocalDate from, LocalDate to) {
        lock.readLock().lock();
        try {
            IntBuffer days = epochDays.get(instrument);
            if (days == null) return List.of();

            int fromIdx = ceilingIndex(days, (int) from.toEpochDay());
            int toIdx   = floorIndex(days,   (int) to.toEpochDay());

            if (fromIdx >= days.limit() || toIdx < 0 || fromIdx > toIdx) return List.of();

            DoubleBuffer prices = closes.get(instrument);
            List<PriceRecord> result = new ArrayList<>(toIdx - fromIdx + 1);
            for (int i = fromIdx; i <= toIdx; i++) {
                result.add(new PriceRecord(LocalDate.ofEpochDay(days.get(i)), prices.get(i)));
            }
            return result;
        } finally {
            lock.readLock().unlock();
        }
    }

    public List<BulkEntry> getBulk(List<String> instruments, List<LocalDate> dates) {
        lock.readLock().lock();
        try {
            int[] requestedDays = new int[dates.size()];
            for (int i = 0; i < dates.size(); i++) {
                requestedDays[i] = (int) dates.get(i).toEpochDay();
            }

            List<BulkEntry> results = new ArrayList<>(instruments.size() * dates.size());

            for (String instrument : instruments) {
                IntBuffer days = epochDays.get(instrument);
                if (days == null) {
                    for (LocalDate date : dates) {
                        results.add(new BulkEntry(instrument, date, null, null));
                    }
                    continue;
                }

                DoubleBuffer prices = closes.get(instrument);
                for (int di = 0; di < dates.size(); di++) {
                    int idx = floorIndex(days, requestedDays[di]);
                    if (idx < 0) {
                        results.add(new BulkEntry(instrument, dates.get(di), null, null));
                    } else {
                        results.add(new BulkEntry(
                                instrument,
                                dates.get(di),
                                LocalDate.ofEpochDay(days.get(idx)),
                                prices.get(idx)));
                    }
                }
            }

            return results;
        } finally {
            lock.readLock().unlock();
        }
    }

    public Optional<InstrumentMetadata> findMetadata(String instrument) {
        return Optional.ofNullable(metadata.get(instrument));
    }

    public Collection<InstrumentMetadata> allMetadata() {
        return metadata.values();
    }

    // --- binary search helpers ---

    /**
     * Greatest index i such that buf[i] <= target, or -1 if target is before all elements.
     * Requires buf to be sorted ascending.
     */
    public static int floorIndex(IntBuffer buf, int target) {
        int lo = 0, hi = buf.limit() - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int val = buf.get(mid);
            if (val == target) return mid;
            if (val < target)  lo = mid + 1;
            else               hi = mid - 1;
        }
        return lo - 1;
    }

    /**
     * Smallest index i such that buf[i] >= target, or buf.limit() if target is beyond all elements.
     */
    static int ceilingIndex(IntBuffer buf, int target) {
        int lo = 0, hi = buf.limit();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (buf.get(mid) < target) lo = mid + 1;
            else                       hi = mid;
        }
        return lo;
    }

    // int[] overloads kept for unit tests — IntBuffer.wrap() is a zero-copy view of the array.
    public static int floorIndex(int[] arr, int target) {
        return floorIndex(IntBuffer.wrap(arr), target);
    }

    static int ceilingIndex(int[] arr, int target) {
        return ceilingIndex(IntBuffer.wrap(arr), target);
    }

    public record BulkEntry(
            String instrument,
            LocalDate requestedDate,
            LocalDate effectiveDate,
            Double close) {}
}

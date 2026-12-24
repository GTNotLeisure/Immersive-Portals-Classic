package dev.immersiveportals.classic.compat.roxy;

import java.util.List;

import org.rocksdb.ColumnFamilyHandle;
import org.rocksdb.FlushOptions;
import org.rocksdb.RocksDB;
import org.rocksdb.RocksDBException;

public class RoxyStorageTemplate {

    private RoxyStorageTemplate() {}

    private static long[] ipclassic$queueFlush(RocksDB db, ColumnFamilyHandle sections, ColumnFamilyHandle mappings,
        long minimumBytes) throws RocksDBException {
        long writes = db.getLongProperty(sections, "rocksdb.num-entries-active-mem-table");
        long bytes = db.getLongProperty(sections, "rocksdb.cur-size-active-mem-table");
        if (writes < 16_384 && bytes < minimumBytes) return null;
        if (db.getLongProperty(sections, "rocksdb.mem-table-flush-pending") != 0) return null;
        try (var options = new FlushOptions()) {
            options.setWaitForFlush(false);
            options.setAllowWriteStall(false);
            db.flush(options, List.of(sections, mappings));
        }
        return new long[] { writes, bytes };
    }
}

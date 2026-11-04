package edu.fudan.campus.maintenance.repair;

/** M1 boundary. No database access or unreviewed HTTP contract is implemented here. */
@FunctionalInterface
public interface RoomDirectory {
    RoomSnapshot requireRoom(long roomId);

    record RoomSnapshot(long id, String name) {
        public RoomSnapshot {
            if (id <= 0 || name == null || name.isBlank()
                    || name.codePointCount(0, name.length()) > 100) {
                throw new IllegalArgumentException("Invalid room snapshot");
            }
        }
    }
}

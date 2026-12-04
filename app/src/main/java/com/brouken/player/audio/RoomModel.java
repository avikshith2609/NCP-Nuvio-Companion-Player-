package com.brouken.player.audio;

/**
 * Where the room responses of the virtual surround come from: synthesised ({@link RoomParams})
 * or measured and loaded from a file ({@link HesuviResponses}). Two models are equal when they
 * give the same responses.
 */
public abstract class RoomModel {

    RoomModel() {
    }

    /** Identifies the responses (cache key). */
    abstract String key();

    @Override
    public final boolean equals(Object o) {
        return o instanceof RoomModel && ((RoomModel) o).key().equals(key());
    }

    @Override
    public final int hashCode() {
        return key().hashCode();
    }

    @Override
    public String toString() {
        return key();
    }
}

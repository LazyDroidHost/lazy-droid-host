package io.github.lazydroidhost.runner;

import android.os.ParcelFileDescriptor;
import io.github.lazydroidhost.runner.IEnding;

// How the main app talks to a Runner. The two are updated apart from each other, so only add to the end.
interface IRunner {
    /** Whether the files of this version are here. */
    boolean has(String site, String version);

    /** Takes the files of a version as a zip, and forgets the other versions. The data stays. */
    void install(String site, String version, in ParcelFileDescriptor zip);

    /**
     * Starts a program, after the one before it has ended. [data] names the folder it may write to. [environment] has names
     * and values in turn. What it prints goes to [output]. Returns the ID of its process.
     */
    int start(String site, String version, String program, String data, in String[] environment, in ParcelFileDescriptor output, IEnding ending);

    /** Asks it to end, and ends it if it doesn't. Returns when it's gone. */
    void stop(String site);

    /** Deletes the program and all of its data. */
    void remove(String site);

    /** Processor time in milliseconds and memory in bytes, of the program and what it has started. Empty if it doesn't run. */
    long[] usage(String site);

    /** The size of its data, and of its files. */
    long[] disk(String site);

    // Since version 2. Version 1 answers with 0 here, and does nothing for the others.

    /** Which of these a Runner knows. */
    int version();

    /**
     * Before a new version touches the data in the folder [data], keeps a copy of it under the name [copy], and deletes
     * older copies. Does nothing if that copy is there already. The program has to be stopped.
     */
    void keep(String site, String data, String copy);

    /** Puts the copy back in the place of the data. Does nothing if there is no such copy, because that has happened already. */
    void restore(String site, String data, String copy);

    /** Deletes the copies. The data stays. */
    void forget(String site);
}

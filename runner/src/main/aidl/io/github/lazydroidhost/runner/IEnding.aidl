package io.github.lazydroidhost.runner;

oneway interface IEnding {
    /** The program has ended by itself. Above 128, it's 128 and the number of the signal that ended it. */
    void ended(int code);
}

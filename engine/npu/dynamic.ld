/* Room for one more entry in the library's table, filled by finish_elf.py. */
OVERWRITE_SECTIONS { .dynamic : { *(.dynamic) LONG(0); LONG(0); } }

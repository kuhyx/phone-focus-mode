/// Off the web (tests) the state lives in memory.
library;

String? _memory;

/// The saved state, or null on a first visit.
String? readStore() => _memory;

/// Replaces the saved state; null forgets it.
void writeStore(String? value) => _memory = value;

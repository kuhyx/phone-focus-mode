/// The visitor's own localStorage.
library;

import 'package:web/web.dart' as web;

const String _key = 'focus-state';

/// The saved state, or null on a first visit.
String? readStore() => web.window.localStorage.getItem(_key);

/// Replaces the saved state; null forgets it.
void writeStore(String? value) {
  try {
    if (value == null) {
      web.window.localStorage.removeItem(_key);
    } else {
      web.window.localStorage.setItem(_key, value);
    }
  } on Object {
    // A full or blocked storage must not stop the demo.
  }
}

When the native checks cannot read an array, they now clear the Java exception and return their refusal, so the request is refused as unreadable instead of failing with an exception.

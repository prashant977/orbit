package org.json;

/** Test-only stub so sandbox JVM tests can run real AiPlanner HTTP/parse
 *  code (android.jar org.json methods throw "Stub!"). Not shipped in APK:
 *  the APK build compiles only app/src/main/java. */
public class JSONException extends Exception {
    public JSONException(String message) { super(message); }
    public JSONException(String message, Throwable cause) {
        super(message, cause);
    }
}

/* SPDX-License-Identifier: GPL-3.0-only; test-only JVM shim, never packaged in APK. */
package android.util;
public class Log {
 public static int d(String t,String m){return 0;}
 public static int i(String t,String m){return 0;}
 public static int w(String t,String m){System.out.println(t+": "+m);return 0;}
 public static int e(String t,String m){return 0;}
 public static String getStackTraceString(Throwable t){return t.toString();}
 public static boolean isLoggable(String t,int l){return true;}
}

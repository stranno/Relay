/* SPDX-License-Identifier: GPL-3.0-only; test-only JVM shim, never packaged in APK. */
package android.util;
import java.util.*;
public class SparseArray<E> {
 private final TreeMap<Integer,E> m=new TreeMap<>();
 public SparseArray(){}
 public SparseArray(int capacity){}
 public E get(int key){return m.get(key);}
 public E get(int key,E def){return m.getOrDefault(key,def);}
 public void put(int key,E value){m.put(key,value);}
 public void append(int key,E value){put(key,value);}
 public int size(){return m.size();}
 public int keyAt(int index){return new ArrayList<>(m.keySet()).get(index);}
 public E valueAt(int index){return new ArrayList<>(m.values()).get(index);}
 public void clear(){m.clear();}
 public void remove(int key){m.remove(key);}
}

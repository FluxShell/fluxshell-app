package com.termux.shared.data;
import java.util.*;
public final class FluxBiMap<K,V> extends AbstractMap<K,V> {
 private final Map<K,V> forward;
 private final FluxBiMap<V,K> reverse;
 private FluxBiMap(Map<K,V> f,Map<V,K> r){forward=Collections.unmodifiableMap(new LinkedHashMap<>(f));reverse=new FluxBiMap<>(r,this);}
 private FluxBiMap(Map<K,V> f,FluxBiMap<V,K> r){forward=Collections.unmodifiableMap(new LinkedHashMap<>(f));reverse=r;}
 public FluxBiMap<V,K> inverse(){return reverse;}
 public V get(Object key){return forward.get(key);}
 public boolean containsKey(Object key){return forward.containsKey(key);}
 public boolean containsValue(Object value){return reverse.containsKey(value);}
 public int size(){return forward.size();}
 public Set<K> keySet(){return forward.keySet();}
 public Set<V> values(){return reverse.keySet();}
 public Set<Entry<K,V>> entrySet(){return forward.entrySet();}
 public static final class Builder<K,V>{
  private final Map<K,V> f=new LinkedHashMap<>();
  private final Map<V,K> r=new LinkedHashMap<>();
  public Builder<K,V> put(K k,V v){Objects.requireNonNull(k);Objects.requireNonNull(v);if(f.containsKey(k)||r.containsKey(v))throw new IllegalArgumentException("Duplicate mapping");f.put(k,v);r.put(v,k);return this;}
  public FluxBiMap<K,V> build(){return new FluxBiMap<>(f,r);}
 }
}

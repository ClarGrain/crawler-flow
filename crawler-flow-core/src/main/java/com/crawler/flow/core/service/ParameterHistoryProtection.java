package com.crawler.flow.core.service;

import java.util.*;

/** Keep secret-like and explicitly sensitive parameters out of persistent history and API echoes.
 * A redacted history cannot be automatically replayed: require the user to supply fresh values. */
public final class ParameterHistoryProtection {
    private static final String REDACTED="[敏感参数已隐藏，请重新输入]";
    private static final Set<String> SECRET_NAMES=Set.of("password","passwd","pwd","secret","clientsecret",
        "apikey","token","accesstoken","refreshtoken","authorization","cookie","session","sessionid","bearertoken","privatekey");

    private ParameterHistoryProtection() {}

    public static boolean sensitiveName(String name) {
        String normalized=Objects.toString(name,"").toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]","");
        return SECRET_NAMES.stream().anyMatch(key->normalized.equals(key)
            || (key.length()>3 && normalized.endsWith(key)));
    }

    static Set<String> sensitiveFields(List<Map<String,Object>> schema) {
        Set<String> names=new HashSet<>();
        for (var field:schema) {
            String name=Objects.toString(field.get("name"),"");
            if (Boolean.TRUE.equals(field.get("sensitive"))||sensitiveName(name)) names.add(name);
        }
        return names;
    }

    public static Map<String,Object> redact(String xml,Map<String,Object> params) {
        return redact(FlowTransferService.parseParamSchema(xml),params);
    }

    static Map<String,Object> redact(List<Map<String,Object>> schema,Map<String,Object> params) {
        Set<String> sensitive=sensitiveFields(schema);
        Map<String,Object> copy=new LinkedHashMap<>();
        if (params!=null) params.forEach((key,value)->copy.put(key,
            sensitive.contains(key)||sensitiveName(key) ? REDACTED : visit(value)));
        return copy;
    }

    private static Object visit(Object value) {
        if (value instanceof Map<?,?> map) {
            Map<String,Object> copy=new LinkedHashMap<>();
            map.forEach((k,v)->{
                String key=String.valueOf(k);
                copy.put(key,sensitiveName(key)?REDACTED:visit(v));
            });
            return copy;
        }
        if (value instanceof List<?> list) return list.stream().map(ParameterHistoryProtection::visit).toList();
        return value;
    }

    public static boolean requiresFreshValues(String xml,Map<String,Object> params) {
        return containsMarker(redact(xml,params));
    }

    private static boolean containsMarker(Object value) {
        if (REDACTED.equals(value)) return true;
        if (value instanceof Map<?,?> map) return map.values().stream().anyMatch(ParameterHistoryProtection::containsMarker);
        if (value instanceof List<?> list) return list.stream().anyMatch(ParameterHistoryProtection::containsMarker);
        return false;
    }

    public static List<Map<String,Object>> publicSchema(List<Map<String,Object>> schema) {
        Set<String> sensitive=sensitiveFields(schema);
        return schema.stream().map(field->{
            Map<String,Object> copy=new LinkedHashMap<>(field);
            if(sensitive.contains(Objects.toString(field.get("name"),""))){
                copy.put("sensitive",true);
                copy.remove("default");
            }
            return copy;
        }).toList();
    }
}

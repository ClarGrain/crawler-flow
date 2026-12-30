package com.crawler.flow.core.service;
import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import org.junit.jupiter.api.Test;
class DataQualityAcceptanceServiceTest {
 @Test void validatesRulesAndDetectsQualityAndVolumeViolations(){
  assertThrows(IllegalArgumentException.class,()->DataQualityAcceptanceService.normalize(Map.of("duplicate",101)));
  assertThrows(IllegalArgumentException.class,()->DataQualityAcceptanceService.normalize(Map.of("minValue",10,"maxValue",1)));
  var rules=DataQualityAcceptanceService.normalize(Map.of("min",2,"required","name","numeric","price","rangeField","price","minValue",1,"maxValue",20,"drop",20));
  var result=DataQualityAcceptanceService.assess(List.of(Map.of("name","a","price",30)),rules,1,10L);
  assertFalse((Boolean)result.get("passed"));
  assertEquals(3,((List<?>)result.get("issues")).size());
 }
 @Test void zeroAndFalseAreNotEmptyAndLargeSamplesAreDisclosed(){
  var result=DataQualityAcceptanceService.assess(List.of(Map.of("id",false,"value",0)),Map.of("required","id,value","numeric","value"),1,null);
  assertTrue((Boolean)result.get("passed"));
  assertTrue((Boolean)DataQualityAcceptanceService.assess(List.of(),Map.of(),5001,null).get("limited"));
 }
}

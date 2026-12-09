package com.campusai.timetable;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.junit.jupiter.api.Assertions.*;

class AcademicClassNamesTest {
    @ParameterizedTest
    @CsvSource({
        "25物联网工程(本)1班,2025级物联网工程（本科）1班,true",
        "25物联网工程(本)1班,物联网工程1班,true",
        "25物联网工程(本)1班,物联网工程一班,true",
        "25物联网工程(本)11班,物联网工程十一班,true",
        "25物联网工程(本)21班,物联网工程二十一班,true",
        "25物联网工程(本)1班,25物联网工程(专)1班,false",
        "25物联网工程(本)1班,24物联网工程(本)1班,false",
        "25物联网工程(本)1班,25物联网工程(本)2班,false",
        "25物联网工程(本)1班,25物联网应用工程(本)1班,false",
        "25物联网工程(本)1班,25物联网1班,false",
        "25物联网工程(本)1班,25物联网工程1班A组,false",
        "25物联网工程(本)1班,25物联网工程十十班,false",
        "25物联网工程(本)1班,物联网工程,false",
        "25物联网工程(本)1班,25物联网工程00班,false",
        "25物联网工程(本)1班,25物联网工程(本)(专)1班,false"
    })
    void comparesOnlyExplicitClassStructure(String first,String second,boolean expected) {
        assertEquals(expected,AcademicClassNames.sameMeaning(first,second));
        assertEquals(expected,AcademicClassNames.sameMeaning(second,first));
    }
}

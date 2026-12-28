// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.gis;

import com.agentscopemap.config.AmapProperties;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class CoordinateConverterTest {

    @Test
    void gcj02AndWgs84RoundTripShouldBeHighlyAccurate() {
        double wgsLng = 120.164052;
        double wgsLat = 30.254642;

        double[] gcj = CoordinateConverter.wgs84ToGcj02(wgsLng, wgsLat);
        assertThat(gcj[0]).isNotEqualTo(wgsLng);
        assertThat(gcj[1]).isNotEqualTo(wgsLat);

        double[] restored = CoordinateConverter.gcj02ToWgs84(gcj[0], gcj[1]);
        assertThat(restored[0]).isCloseTo(wgsLng, within(1e-5));
        assertThat(restored[1]).isCloseTo(wgsLat, within(1e-5));
    }

    @Test
    void outOfChinaCoordinatesShouldNotBeShifted() {
        double[] london = CoordinateConverter.gcj02ToWgs84(-0.1276, 51.5072);
        assertThat(london[0]).isCloseTo(-0.1276, within(1e-6));
        assertThat(london[1]).isCloseTo(51.5072, within(1e-6));
    }

    @Test
    void toggleDisabledShouldPassCoordinatesUnchanged() {
        AmapProperties props = new AmapProperties();
        props.setCoordConvertToWgs84(false);
        CoordinateConverter converter = new CoordinateConverter(props);

        double[] pt = converter.parseAndConvertLocation("120.164052,30.254642");
        assertThat(pt).isNotNull();
        assertThat(pt[0]).isCloseTo(120.164052, within(1e-6));
        assertThat(pt[1]).isCloseTo(30.254642, within(1e-6));
    }

    @Test
    void parsePolylineShouldConvertAllValidPoints() {
        AmapProperties props = new AmapProperties();
        props.setCoordConvertToWgs84(true);
        CoordinateConverter converter = new CoordinateConverter(props);

        List<double[]> pts = converter.parseAndConvertPolyline("120.164052,30.254642;120.170000,30.260000;bad;120.180000,30.270000");
        assertThat(pts).hasSize(3);
        assertThat(pts.get(0)[0]).isNotEqualTo(120.164052);
    }
}

package try10_in;

public class A_testIssue3344_record {

	static int calculate() {
		record Marker(int value) {
		}
		int total = 0;
		Marker marker = new Marker(7);
		for (int value = 0; value < 5; value++) {
			/*]*/total += marker.value() + value;/*[*/
		}
		return total;
	}
}

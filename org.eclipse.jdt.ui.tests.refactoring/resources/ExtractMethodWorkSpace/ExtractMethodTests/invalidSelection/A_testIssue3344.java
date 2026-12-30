package invalidSelection;

public class A_testIssue3344 {

	static int calculate() {
		class Marker {
			int value() {
				return 7;
			}
		}
		int total = 0;
		Marker marker = new Marker();
		for (int value = 0; value < 5; value++) {
			/*]*/total += marker.value() + value;/*[*/
		}
		return total;
	}
}

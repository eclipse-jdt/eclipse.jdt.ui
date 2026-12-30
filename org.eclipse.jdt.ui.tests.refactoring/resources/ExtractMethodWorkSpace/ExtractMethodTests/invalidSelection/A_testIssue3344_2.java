package invalidSelection;

import java.util.ArrayList;
import java.util.List;

public class A_testIssue3344_2 {

	static int calculate() {
		class Marker {
			int v;
		}
		int total = 0;
		List<Marker> list = new ArrayList<>();
		for (int value = 0; value < 5; value++) {
			/*]*/total += list.size() + value;/*[*/
		}
		return total;
	}
}

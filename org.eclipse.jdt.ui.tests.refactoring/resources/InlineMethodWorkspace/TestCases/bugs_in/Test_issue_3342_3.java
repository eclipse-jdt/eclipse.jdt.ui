package bugs_in;

public class Test_issue_3342_3 {
	static class A {
		private int x= 3;

		int m() {
			return x;
		}

		class Inner {
			int run() {
				return /*]*/m/*[*/();
			}
		}
	}
}
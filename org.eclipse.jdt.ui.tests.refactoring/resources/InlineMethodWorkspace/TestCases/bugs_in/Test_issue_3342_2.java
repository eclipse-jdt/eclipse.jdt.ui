package bugs_in;

public class Test_issue_3342_2 {
	static class A {
		private int x= 3;

		int m() {
			return x;
		}
	}

	static class Other {
		int run() {
			return new A()./*]*/m/*[*/();
		}
	}
}
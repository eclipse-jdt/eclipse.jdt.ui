package bugs_in;

public class Test_issue_3342_6 {
	static class A {
		private int m() {
			return 1;
		}
	}

	static class Sub extends A {
		int run() {
			return super./*]*/m/*[*/();
		}
	}
}

package bugs_in;

public class Test_issue_3342_7 {
	static class A {
		private static int X= 3;

		int m() {
			return X;
		}
	}

	static class Sub extends A {
		int run() {
			return this./*]*/m/*[*/();
		}
	}
}

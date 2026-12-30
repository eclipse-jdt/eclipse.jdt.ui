package bugs_in;

public class Test_issue_3342_8 {
	static class A {
		private static int X= 3;

		static int m() {
			return A.X;
		}
	}

	static class Sub extends A {
		int run() {
			return /*]*/m/*[*/();
		}
	}
}

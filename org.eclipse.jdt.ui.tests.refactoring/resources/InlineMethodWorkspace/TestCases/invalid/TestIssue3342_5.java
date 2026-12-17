package invalid;

public class TestIssue3342_5 {
	static class A {
		private int x= 3;

		int m() {
			return x;
		}

		class Sub extends A {
			int run() {
				return /*]*/m/*[*/();
			}
		}
	}
}

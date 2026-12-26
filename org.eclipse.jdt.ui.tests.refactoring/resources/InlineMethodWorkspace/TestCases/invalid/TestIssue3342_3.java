package invalid;

public class TestIssue3342_3 {
	static class A {
		private int x= 3;

		int m() {
			return x;
		}
	}

	static class Sub extends A {
	}

	int run() {
		return new Sub()./*]*/m/*[*/();
	}
}

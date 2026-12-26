package invalid;

public class TestIssue3342 {
	static class A {
		private int x= 3;

		int m() {
			return x;
		}
	}

	static class Sub extends A {
		void run() {
			int v= /*]*/m/*[*/();
			System.out.println(v);
		}
	}
}
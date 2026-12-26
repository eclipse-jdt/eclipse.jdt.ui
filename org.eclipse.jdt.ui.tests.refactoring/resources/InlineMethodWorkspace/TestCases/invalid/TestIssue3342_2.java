package invalid;

public class TestIssue3342_2 {
	static class A {
		private int x= 3;

		int m() {
			return this.x;
		}
	}

	static class Sub extends A {
		void run() {
			int v= /*]*/m/*[*/();
			System.out.println(v);
		}
	}
}
package bugs_in;

public class Test_issue_3342_4 {
	static class A {
		private int x= 3;

		static boolean same(A o) {
			return o.x == 1;
		}
	}

	static class Sub extends A {
		boolean run(A o) {
			return /*]*/same/*[*/(o);
		}
	}
}

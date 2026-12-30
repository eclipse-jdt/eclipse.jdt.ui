package p1;

import java.lang.annotation.ElementType;
import java.lang.annotation.Target;
import java.util.List;

@Target(ElementType.TYPE_USE)
@interface Ann {
}

class User {

	List<@Ann Moved> list;

	List<? extends @Ann Moved> wildcard;

	Object created= new @Ann Moved();

}